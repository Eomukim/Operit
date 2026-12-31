package com.ai.assistance.operit.ui.features.setup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.ai.assistance.operit.api.chat.llmprovider.LlamaProvider
import com.ai.assistance.operit.data.model.ApiProviderType
import com.ai.assistance.operit.data.preferences.FunctionalConfigManager
import com.ai.assistance.operit.data.preferences.ModelConfigManager
import com.ai.assistance.operit.util.AppLogger
import java.io.File

/**
 * Nanbeige4.3-3B-Uncensored (Q4_K_M) 기본 로컬 모델 설정값과 자동 등록 로직.
 *
 * 모델 저장소와 파일명, 크기는 고정값이다. 다른 모델로 대체하지 않는다.
 */
object NanbeigeModel {
    private const val TAG = "NanbeigeModel"

    const val REPO_ID = "hletrd/Nanbeige4.3-3B-Uncensored-GGUF"
    const val FILE_NAME = "Nanbeige4.3-3B-Uncensored-Q4_K_M.gguf"
    const val DOWNLOAD_URL =
        "https://huggingface.co/hletrd/Nanbeige4.3-3B-Uncensored-GGUF/resolve/main/Nanbeige4.3-3B-Uncensored-Q4_K_M.gguf"
    const val REPO_PAGE_URL = "https://huggingface.co/hletrd/Nanbeige4.3-3B-Uncensored-GGUF"

    /** Hugging Face LFS 메타데이터로 확인한 정확한 파일 크기(바이트). */
    const val EXPECTED_SIZE_BYTES = 2_574_808_416L

    /** 다운로드 시작 전에 요구하는 최소 여유 저장공간(약 3.5 GiB). */
    const val REQUIRED_FREE_STORAGE_BYTES = 3_758_096_384L

    /** 자동 등록 시 사용할 기본 컨텍스트 크기. */
    const val DEFAULT_CONTEXT_SIZE = 8192

    private const val PART_SUFFIX = ".part"

    fun modelDir(): File = LlamaProvider.getModelsDir()

    fun modelFile(): File = File(modelDir(), FILE_NAME)

    fun partFile(): File = File(modelDir(), "$FILE_NAME$PART_SUFFIX")

    /** 최종 경로에 올바른 크기의 모델 파일이 있는지 확인한다. */
    fun isInstalled(): Boolean {
        val file = modelFile()
        return file.isFile && file.length() == EXPECTED_SIZE_BYTES
    }

    /** 공용 Downloads 폴더에 쓰기 위한 '모든 파일 접근' 권한 보유 여부. */
    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * 기본 모델 설정(default)을 내장 llama.cpp 제공자와 이 모델로 등록·활성화한다.
     * 컨텍스트 크기는 8192로 설정한다.
     */
    suspend fun registerAsDefaultLlamaConfig(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext
            val configManager = ModelConfigManager(appContext)
            val current =
                configManager.getModelConfig(ModelConfigManager.DEFAULT_CONFIG_ID) ?: return false

            if (current.apiProviderType != ApiProviderType.LLAMA_CPP ||
                current.modelName != FILE_NAME ||
                current.llamaContextSize != DEFAULT_CONTEXT_SIZE
            ) {
                configManager.updateApiSettingsFull(
                    configId = ModelConfigManager.DEFAULT_CONFIG_ID,
                    apiKey = "",
                    apiEndpoint = "",
                    modelName = FILE_NAME,
                    apiProviderType = ApiProviderType.LLAMA_CPP,
                    apiProviderTypeId = ApiProviderType.LLAMA_CPP.name,
                    mnnForwardType = current.mnnForwardType,
                    mnnThreadCount = current.mnnThreadCount,
                    llamaThreadCount = current.llamaThreadCount.coerceAtLeast(1),
                    llamaContextSize = DEFAULT_CONTEXT_SIZE,
                    llamaGpuLayers = current.llamaGpuLayers.coerceAtLeast(0),
                    enableDirectImageProcessing = current.enableDirectImageProcessing,
                    enableDirectAudioProcessing = current.enableDirectAudioProcessing,
                    enableDirectVideoProcessing = current.enableDirectVideoProcessing,
                    enableGoogleSearch = current.enableGoogleSearch,
                    enableDeepSeekWebSearch = current.enableDeepSeekWebSearch,
                    enableCodexWebSearch = current.enableCodexWebSearch,
                    enableClaude1hPromptCache = current.enableClaude1hPromptCache,
                    enableToolCall = current.enableToolCall
                )
            }

            // 채팅 기능이 다른 설정을 가리키고 있다면 기본 설정으로 되돌린다.
            val functionalConfigManager = FunctionalConfigManager(appContext)
            val chatMapping =
                functionalConfigManager.getConfigMappingForFunction(
                    com.ai.assistance.operit.data.model.FunctionType.CHAT
                )
            if (chatMapping.configId != ModelConfigManager.DEFAULT_CONFIG_ID ||
                chatMapping.modelIndex != 0
            ) {
                functionalConfigManager.setConfigForFunction(
                    com.ai.assistance.operit.data.model.FunctionType.CHAT,
                    ModelConfigManager.DEFAULT_CONFIG_ID,
                    0
                )
            }
            true
        } catch (e: Exception) {
            AppLogger.e(TAG, "Failed to register Nanbeige model config", e)
            false
        }
    }
}
