package com.ai.assistance.operit.ui.features.setup

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ai.assistance.operit.R
import com.ai.assistance.operit.util.AppLogger
import java.util.Locale

private const val TAG = "NanbeigeSetupScreen"

/**
 * 첫 실행 시 Nanbeige4.3-3B-Uncensored 모델을 자동으로 내려받고,
 * 완료(또는 이미 존재)되면 기본 llama.cpp 모델로 등록한 뒤 메인 채팅 화면으로 넘어가는 화면.
 */
@Composable
fun NanbeigeSetupScreen(onSetupComplete: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val manager = remember { NanbeigeDownloadManager.getInstance(context) }
    val state by manager.state.collectAsState()

    var token by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf(NanbeigeModel.isInstalled()) }
    var hasStorageAccess by remember { mutableStateOf(NanbeigeModel.hasAllFilesAccess(context)) }
    var pendingMobileConfirm by remember { mutableStateOf(false) }
    var registering by remember { mutableStateOf(false) }
    var registerFailed by remember { mutableStateOf(false) }
    var registerAttempt by remember { mutableStateOf(0) }
    var initialCheckDone by remember { mutableStateOf(false) }
    var autoStartAttempted by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            manager.importFromUri(uri)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasStorageAccess = NanbeigeModel.hasAllFilesAccess(context)
                val nowInstalled = NanbeigeModel.isInstalled()
                if (nowInstalled) installed = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        installed = NanbeigeModel.isInstalled()
        initialCheckDone = true
    }

    // 첫 실행 시 모델이 없으면 자동으로 다운로드를 시작한다(모바일 데이터면 확인을 먼저 받는다).
    LaunchedEffect(initialCheckDone, hasStorageAccess, installed) {
        if (!initialCheckDone || autoStartAttempted) return@LaunchedEffect
        if (installed || NanbeigeModel.isInstalled()) return@LaunchedEffect
        if (!hasStorageAccess) return@LaunchedEffect
        if (manager.state.value !is NanbeigeDownloadState.Idle) return@LaunchedEffect
        autoStartAttempted = true
        if (isUnmeteredNetwork(context)) {
            manager.start(token)
        } else {
            pendingMobileConfirm = true
        }
    }

    val downloadCompleted = state is NanbeigeDownloadState.Completed
    LaunchedEffect(installed, downloadCompleted, registerAttempt) {
        if ((installed || downloadCompleted) && !registering) {
            registering = true
            registerFailed = false
            val ok = NanbeigeModel.registerAsDefaultLlamaConfig(context)
            registering = false
            if (ok) {
                onSetupComplete()
            } else {
                registerFailed = true
            }
        }
    }

    val busy = state is NanbeigeDownloadState.Downloading ||
        state is NanbeigeDownloadState.Copying ||
        state is NanbeigeDownloadState.Verifying

    fun beginDownload() {
        hasStorageAccess = NanbeigeModel.hasAllFilesAccess(context)
        if (!hasStorageAccess) return
        manager.start(token)
    }

    fun requestStart() {
        if (isUnmeteredNetwork(context)) {
            beginDownload()
        } else {
            pendingMobileConfirm = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.nanbeige_setup_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = stringResource(R.string.nanbeige_setup_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.nanbeige_setup_model_file, NanbeigeModel.FILE_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(
                        R.string.nanbeige_setup_model_size,
                        NanbeigeModel.EXPECTED_SIZE_BYTES.toString()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.nanbeige_setup_model_repo),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!initialCheckDone || registering) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(
                        if (registering) R.string.nanbeige_setup_registered
                        else R.string.nanbeige_setup_checking
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            return@Column
        }

        if (registerFailed) {
            Text(
                text = stringResource(R.string.nanbeige_setup_register_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            Button(onClick = { registerAttempt += 1 }) {
                Text(stringResource(R.string.nanbeige_setup_register_retry))
            }
            return@Column
        }

        OutlinedButton(
            onClick = { openUrl(context, NanbeigeModel.REPO_PAGE_URL) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        ) {
            Text(stringResource(R.string.nanbeige_setup_open_model_page))
        }

        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.nanbeige_setup_token_label)) },
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation()
        )
        Text(
            text = stringResource(R.string.nanbeige_setup_token_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val currentState = state
        if (currentState is NanbeigeDownloadState.Failed && currentState.authRequired) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    text = stringResource(R.string.nanbeige_setup_gate_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (!hasStorageAccess) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.nanbeige_setup_permission_needed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    OutlinedButton(onClick = { openAllFilesAccessSettings(context) }) {
                        Text(stringResource(R.string.nanbeige_setup_open_settings))
                    }
                }
            }
        }

        when (currentState) {
            is NanbeigeDownloadState.Downloading -> {
                val fraction = if (currentState.totalBytes > 0) {
                    (currentState.downloadedBytes.toFloat() / currentState.totalBytes.toFloat())
                        .coerceIn(0f, 1f)
                } else 0f
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = stringResource(
                        R.string.nanbeige_setup_downloading,
                        formatBytes(currentState.downloadedBytes),
                        formatBytes(currentState.totalBytes),
                        formatBytes(currentState.bytesPerSecond)
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = { manager.cancel() }) {
                    Text(stringResource(R.string.nanbeige_setup_cancel))
                }
            }

            is NanbeigeDownloadState.Copying -> {
                val fraction = if (currentState.totalBytes > 0) {
                    (currentState.copiedBytes.toFloat() / currentState.totalBytes.toFloat())
                        .coerceIn(0f, 1f)
                } else 0f
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = stringResource(
                        R.string.nanbeige_setup_copying,
                        formatBytes(currentState.copiedBytes),
                        formatBytes(currentState.totalBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = { manager.cancel() }) {
                    Text(stringResource(R.string.nanbeige_setup_cancel))
                }
            }

            is NanbeigeDownloadState.Verifying -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(R.string.nanbeige_setup_verifying),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            is NanbeigeDownloadState.Paused -> {
                Text(
                    text = stringResource(
                        R.string.nanbeige_setup_paused,
                        formatBytes(currentState.downloadedBytes),
                        formatBytes(currentState.totalBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = { requestStart() }, enabled = hasStorageAccess) {
                    Text(stringResource(R.string.nanbeige_setup_resume))
                }
            }

            is NanbeigeDownloadState.InsufficientStorage -> {
                Text(
                    text = stringResource(
                        R.string.nanbeige_setup_insufficient_storage,
                        formatBytes(currentState.requiredBytes),
                        formatBytes(currentState.availableBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Button(onClick = { requestStart() }, enabled = hasStorageAccess) {
                    Text(stringResource(R.string.nanbeige_setup_retry))
                }
            }

            is NanbeigeDownloadState.Failed -> {
                Text(
                    text = stringResource(R.string.nanbeige_setup_failed, currentState.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Button(onClick = { requestStart() }, enabled = hasStorageAccess) {
                    Text(stringResource(R.string.nanbeige_setup_retry))
                }
            }

            else -> {
                Button(
                    onClick = { requestStart() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = hasStorageAccess
                ) {
                    Text(stringResource(R.string.nanbeige_setup_start))
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider()
        Text(
            text = stringResource(R.string.nanbeige_setup_manual_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        SelectionContainer {
            Text(
                text = stringResource(
                    R.string.nanbeige_setup_manual_message,
                    NanbeigeModel.modelFile().absolutePath
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(
            onClick = { filePicker.launch(arrayOf("*/*")) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.nanbeige_setup_pick_file))
        }
    }

    if (pendingMobileConfirm) {
        AlertDialog(
            onDismissRequest = { pendingMobileConfirm = false },
            title = { Text(stringResource(R.string.nanbeige_setup_mobile_title)) },
            text = { Text(stringResource(R.string.nanbeige_setup_mobile_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingMobileConfirm = false
                        beginDownload()
                    }
                ) {
                    Text(stringResource(R.string.nanbeige_setup_mobile_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMobileConfirm = false }) {
                    Text(stringResource(R.string.nanbeige_setup_cancel))
                }
            }
        )
    }
}

private fun isUnmeteredNetwork(context: Context): Boolean {
    val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = connectivityManager.activeNetwork ?: return true
    val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return true
    return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

private fun openUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        AppLogger.e(TAG, "Failed to open url: $url", e)
        Toast.makeText(context, url, Toast.LENGTH_LONG).show()
    }
}

private fun openAllFilesAccessSettings(context: Context) {
    try {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        AppLogger.e(TAG, "Failed to open storage settings", e)
        try {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        } catch (ignored: Exception) {
            AppLogger.e(TAG, "Failed to open app details settings", ignored)
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "0 B"
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}
