package com.ai.assistance.operit.ui.features.setup

import android.content.Context
import android.net.Uri
import com.ai.assistance.operit.util.AppLogger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

sealed class NanbeigeDownloadState {
    object Idle : NanbeigeDownloadState()
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long
    ) : NanbeigeDownloadState()
    data class Copying(val copiedBytes: Long, val totalBytes: Long) : NanbeigeDownloadState()
    data class Paused(val downloadedBytes: Long, val totalBytes: Long) : NanbeigeDownloadState()
    object Verifying : NanbeigeDownloadState()
    object Completed : NanbeigeDownloadState()
    data class InsufficientStorage(val availableBytes: Long, val requiredBytes: Long) :
        NanbeigeDownloadState()
    data class Failed(val message: String, val authRequired: Boolean = false) :
        NanbeigeDownloadState()
}

/**
 * Nanbeige4.3-3B-Uncensored-Q4_K_M.gguf 전용 다운로드 관리자.
 *
 * - HTTP Range 로 이어받기(.part 파일 유지)
 * - 다운로드 중 취소/재시도, 진행률·속도 제공
 * - 완료 후 크기 검증(EXPECTED_SIZE_BYTES) 뒤 .part → 최종 파일명으로 이름 변경
 * - Hugging Face gated 저장소용 선택적 Authorization 헤더 지원(토큰은 저장하지 않음)
 * - 파일 선택기로 고른 파일 가져오기 지원
 */
class NanbeigeDownloadManager private constructor(context: Context) {

    companion object {
        private const val TAG = "NanbeigeDownloadMgr"

        @Volatile
        private var INSTANCE: NanbeigeDownloadManager? = null

        fun getInstance(context: Context): NanbeigeDownloadManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NanbeigeDownloadManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _state = MutableStateFlow<NanbeigeDownloadState>(NanbeigeDownloadState.Idle)
    val state: StateFlow<NanbeigeDownloadState> = _state.asStateFlow()

    private var job: Job? = null

    @Volatile
    private var activeCall: Call? = null

    fun start(token: String?) {
        if (job?.isActive == true) return
        job = scope.launch { download(token) }
    }

    fun cancel() {
        activeCall?.cancel()
        job?.cancel()
        job = null
    }

    fun importFromUri(uri: Uri) {
        if (job?.isActive == true) return
        job = scope.launch { copyFromUri(uri) }
    }

    private fun fail(message: String, authRequired: Boolean = false) {
        _state.value = NanbeigeDownloadState.Failed(message, authRequired)
    }

    private fun currentPartSize(partFile: File): Long = if (partFile.isFile) partFile.length() else 0L

    private suspend fun download(token: String?) {
        val dir = NanbeigeModel.modelDir()
        val finalFile = NanbeigeModel.modelFile()
        val partFile = NanbeigeModel.partFile()
        try {
            if (NanbeigeModel.isInstalled()) {
                _state.value = NanbeigeDownloadState.Completed
                return
            }
            if (!dir.exists() && !dir.mkdirs()) {
                fail("모델 폴더를 만들 수 없습니다: ${dir.absolutePath}. '모든 파일 접근' 권한을 허용했는지 확인하세요.")
                return
            }
            if (finalFile.isFile) {
                // 예상 크기와 다른 최종 경로 파일은 정리하고 다시 받는다.
                if (!finalFile.delete()) {
                    fail("기존 모델 파일을 정리할 수 없습니다: ${finalFile.absolutePath}")
                    return
                }
            }

            var existing = currentPartSize(partFile)
            if (existing > NanbeigeModel.EXPECTED_SIZE_BYTES) {
                partFile.delete()
                existing = 0L
            }

            val usable = dir.usableSpace
            val remainingRequired =
                if (existing == 0L) {
                    NanbeigeModel.REQUIRED_FREE_STORAGE_BYTES
                } else {
                    (NanbeigeModel.EXPECTED_SIZE_BYTES - existing) +
                        (NanbeigeModel.REQUIRED_FREE_STORAGE_BYTES -
                            NanbeigeModel.EXPECTED_SIZE_BYTES)
                }
            if (usable < remainingRequired) {
                _state.value =
                    NanbeigeDownloadState.InsufficientStorage(usable, remainingRequired)
                return
            }

            _state.value = NanbeigeDownloadState.Downloading(
                existing,
                NanbeigeModel.EXPECTED_SIZE_BYTES,
                0L
            )

            val requestBuilder = Request.Builder()
                .url(NanbeigeModel.DOWNLOAD_URL)
                .header("Accept", "application/octet-stream")
            if (existing > 0L) {
                requestBuilder.header("Range", "bytes=$existing-")
            }
            if (!token.isNullOrBlank()) {
                requestBuilder.header("Authorization", "Bearer ${token.trim()}")
            }

            val call = client.newCall(requestBuilder.build())
            activeCall = call
            call.execute().use { response ->
                val code = response.code
                when {
                    code == 401 || code == 403 -> {
                        fail(
                            "Hugging Face가 이 모델 저장소에 대한 접근을 제한했습니다(HTTP $code). " +
                                "저장소 약관 동의(gated)와 토큰을 확인하세요.",
                            authRequired = true
                        )
                        return
                    }
                    code == 416 -> {
                        if (existing == NanbeigeModel.EXPECTED_SIZE_BYTES &&
                            partFile.length() == NanbeigeModel.EXPECTED_SIZE_BYTES
                        ) {
                            _state.value = NanbeigeDownloadState.Verifying
                            finalizeModelFile(partFile, finalFile)
                        } else {
                            partFile.delete()
                            fail("서버가 이어받기 범위를 거부했습니다(HTTP 416). 다시 시도해 주세요.")
                        }
                        return
                    }
                    code != 200 && code != 206 -> {
                        fail("다운로드 실패: HTTP $code ${response.message}")
                        return
                    }
                }

                val body = response.body
                if (body == null) {
                    fail("다운로드 응답이 비어 있습니다.")
                    return
                }

                var startOffset = existing
                var total: Long
                if (code == 206) {
                    val range = parseContentRange(response.header("Content-Range"))
                    if (range != null) {
                        if (range.first != existing) {
                            partFile.delete()
                            fail("서버의 이어받기 위치가 일치하지 않습니다. 다시 시도해 주세요.")
                            return
                        }
                        total = range.third
                    } else {
                        total =
                            existing +
                                if (body.contentLength() > 0) body.contentLength()
                                else (NanbeigeModel.EXPECTED_SIZE_BYTES - existing)
                    }
                } else {
                    // 서버가 Range 를 무시하고 처음부터 보낸 경우
                    startOffset = 0L
                    total =
                        if (body.contentLength() > 0) body.contentLength()
                        else NanbeigeModel.EXPECTED_SIZE_BYTES
                }

                if (total != NanbeigeModel.EXPECTED_SIZE_BYTES) {
                    fail(
                        "서버 파일 크기($total)가 예상 크기(${NanbeigeModel.EXPECTED_SIZE_BYTES})와 다릅니다. " +
                            "모델 저장소가 변경되었을 수 있습니다."
                    )
                    return
                }

                _state.value =
                    NanbeigeDownloadState.Downloading(startOffset, total, 0L)

                var downloaded = startOffset
                var lastTick = System.nanoTime()
                var lastBytes = downloaded
                var speed = 0L

                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.setLength(startOffset)
                    raf.seek(startOffset)
                    body.byteStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            raf.write(buffer, 0, read)
                            downloaded += read
                            val now = System.nanoTime()
                            val elapsed = now - lastTick
                            if (elapsed >= 500_000_000L) {
                                speed = ((downloaded - lastBytes) * 1_000_000_000L) / elapsed
                                lastTick = now
                                lastBytes = downloaded
                                _state.value = NanbeigeDownloadState.Downloading(
                                    downloaded,
                                    total,
                                    speed
                                )
                            }
                        }
                    }
                }

                AppLogger.i(TAG, "Download stream finished: downloaded=$downloaded total=$total")
                _state.value = NanbeigeDownloadState.Downloading(downloaded, total, speed)
                _state.value = NanbeigeDownloadState.Verifying

                val partSize = partFile.length()
                if (partSize != NanbeigeModel.EXPECTED_SIZE_BYTES) {
                    partFile.delete()
                    fail(
                        "받은 파일 크기($partSize)가 예상 크기(${NanbeigeModel.EXPECTED_SIZE_BYTES})와 달라 다시 받아야 합니다."
                    )
                    return
                }
                finalizeModelFile(partFile, finalFile)
            }
        } catch (e: CancellationException) {
            val size = currentPartSize(partFile)
            _state.value = NanbeigeDownloadState.Paused(size, NanbeigeModel.EXPECTED_SIZE_BYTES)
            throw e
        } catch (e: IOException) {
            AppLogger.e(TAG, "Download failed with IOException", e)
            fail("네트워크 오류: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Download failed", e)
            fail(e.message ?: e.javaClass.simpleName)
        } finally {
            activeCall = null
        }
    }

    private suspend fun copyFromUri(uri: Uri) {
        val dir = NanbeigeModel.modelDir()
        val finalFile = NanbeigeModel.modelFile()
        val partFile = NanbeigeModel.partFile()
        try {
            if (NanbeigeModel.isInstalled()) {
                _state.value = NanbeigeDownloadState.Completed
                return
            }
            if (!dir.exists() && !dir.mkdirs()) {
                fail("모델 폴더를 만들 수 없습니다: ${dir.absolutePath}. '모든 파일 접근' 권한을 허용했는지 확인하세요.")
                return
            }
            if (finalFile.isFile) {
                finalFile.delete()
            }

            val expected = NanbeigeModel.EXPECTED_SIZE_BYTES
            _state.value = NanbeigeDownloadState.Copying(0L, expected)

            val input = appContext.contentResolver.openInputStream(uri)
            if (input == null) {
                fail("선택한 파일을 열 수 없습니다.")
                return
            }

            var copied = 0L
            var lastReported = 0L
            FileOutputStream(partFile, false).use { output ->
                input.use { stream ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - lastReported >= 4L * 1024L * 1024L || copied >= expected) {
                            lastReported = copied
                            _state.value = NanbeigeDownloadState.Copying(copied, expected)
                        }
                    }
                }
            }

            _state.value = NanbeigeDownloadState.Verifying
            if (copied != expected) {
                partFile.delete()
                fail("선택한 파일 크기($copied)가 모델 크기($expected)와 다릅니다.")
                return
            }
            finalizeModelFile(partFile, finalFile)
        } catch (e: CancellationException) {
            _state.value =
                NanbeigeDownloadState.Paused(currentPartSize(partFile), NanbeigeModel.EXPECTED_SIZE_BYTES)
            throw e
        } catch (e: Exception) {
            AppLogger.e(TAG, "Import from uri failed", e)
            fail("파일을 복사하지 못했습니다: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun finalizeModelFile(partFile: File, finalFile: File) {
        if (finalFile.isFile) {
            finalFile.delete()
        }
        if (!partFile.renameTo(finalFile)) {
            fail("다운로드한 파일의 이름을 바꾸지 못했습니다: ${finalFile.absolutePath}")
            return
        }
        val size = finalFile.length()
        if (size != NanbeigeModel.EXPECTED_SIZE_BYTES) {
            finalFile.delete()
            fail("파일 검증에 실패했습니다(크기 $size).")
            return
        }
        AppLogger.i(TAG, "Nanbeige model ready: ${finalFile.absolutePath} ($size bytes)")
        _state.value = NanbeigeDownloadState.Completed
    }

    private fun parseContentRange(header: String?): Triple<Long, Long, Long>? {
        if (header == null) return null
        val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+)").find(header) ?: return null
        return Triple(
            match.groupValues[1].toLong(),
            match.groupValues[2].toLong(),
            match.groupValues[3].toLong()
        )
    }
}
