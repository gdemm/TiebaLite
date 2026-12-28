package com.huanchengfly.tieba.post.ui.widgets.compose

import androidx.compose.material.AlertDialog
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.huanchengfly.tieba.post.BuildConfig
import com.huanchengfly.tieba.post.toastShort
import com.huanchengfly.tieba.post.utils.AppUpdater
import kotlinx.coroutines.launch
import java.io.File

/**
 * 应用内更新弹窗宿主。
 * autoCheck=true：进入主页时静默检查一次，有新版才弹窗；
 * manualCheckSignal 变化：手动检查（关于页按钮），无新版/失败也给提示。
 */
@Composable
fun UpdateDialogHost(
    autoCheck: Boolean = false,
    manualCheckSignal: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }

    suspend fun check(manual: Boolean) {
        val latest = runCatching { AppUpdater.checkLatest() }.getOrNull()
        when {
            latest == null -> if (manual) context.toastShort("检查更新失败，稍后再试")
            AppUpdater.isNewer(latest.version) -> {
                downloadedFile = null
                progress = 0
                release = latest
            }
            manual -> context.toastShort("已是最新版 ${BuildConfig.VERSION_NAME.substringBefore("+")}")
        }
    }

    LaunchedEffect(autoCheck) {
        if (autoCheck) check(manual = false)
    }
    LaunchedEffect(manualCheckSignal) {
        if (manualCheckSignal > 0) check(manual = true)
    }

    val currentRelease = release ?: return
    AlertDialog(
        onDismissRequest = { if (!downloading) release = null },
        title = { Text("发现新版 ${currentRelease.version}") },
        text = {
            Text(
                when {
                    downloading -> "正在下载… $progress%"
                    downloadedFile != null -> "下载完成，点「安装」覆盖升级（同签名，数据保留）。"
                    else -> currentRelease.notes.ifBlank { "应用内下载安装，不用手动去 GitHub。" }
                }
            )
            if (downloading) {
                LinearProgressIndicator(progress = progress / 100f)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading,
                onClick = {
                    val file = downloadedFile
                    when {
                        file != null && AppUpdater.canInstall(context) ->
                            AppUpdater.install(context, file)
                        file != null -> {
                            context.toastShort("先允许「安装未知应用」，回来再点安装")
                            AppUpdater.requestInstallPermission(context)
                        }
                        else -> scope.launch {
                            downloading = true
                            progress = 0
                            runCatching {
                                AppUpdater.download(context, currentRelease) { progress = it }
                            }.onSuccess { downloaded ->
                                downloadedFile = downloaded
                                if (AppUpdater.canInstall(context)) {
                                    AppUpdater.install(context, downloaded)
                                } else {
                                    context.toastShort("下载完成，先允许「安装未知应用」")
                                    AppUpdater.requestInstallPermission(context)
                                }
                            }.onFailure {
                                context.toastShort("下载失败：${it.message}")
                            }
                            downloading = false
                        }
                    }
                }
            ) {
                Text(if (downloadedFile != null) "安装" else "下载安装")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !downloading,
                onClick = { release = null }
            ) {
                Text("稍后")
            }
        }
    )
}
