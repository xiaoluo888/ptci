package com.qingji.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qingji.app.App
import com.qingji.app.ui.theme.C
import com.qingji.app.update.AppUpdateClient
import com.qingji.app.update.GitHubRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.SocketTimeoutException

private const val AUTO_CHECK_INTERVAL = 6 * 60 * 60 * 1000L

@Composable
internal fun UpdatePrompt(manualChecks: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var checking by remember { mutableStateOf(false) }
    // 关闭「本次更新」后会重新进入组合，不重放之前点过的手动检查。
    var handledChecks by rememberSaveable { mutableStateOf(manualChecks) }
    var release by remember { mutableStateOf<GitHubRelease?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    val downloadProgress = remember { MutableStateFlow(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var waitingForPermission by remember { mutableStateOf(false) }

    fun notify(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun download(update: GitHubRelease) {
        if (downloadJob != null) return
        error = null
        downloadProgress.value = 0
        downloadJob = scope.launch {
            try {
                val apk = AppUpdateClient.download(context, update) { percent ->
                    downloadProgress.value = percent
                }
                context.startActivity(AppUpdateClient.installer(context, apk))
                release = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: SocketTimeoutException) {
                error = "下载超时，可以点「下载更新」重试。"
            } catch (e: IOException) {
                error = e.message ?: "下载没成功，请再试一次。"
            } catch (_: Exception) {
                error = "无法打开安卓安装界面，请检查安装权限后再试。"
            } finally {
                downloadJob = null
            }
        }
    }

    val allowInstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        waitingForPermission = false
        release?.let { update ->
            if (context.packageManager.canRequestPackageInstalls()) download(update)
            else error = "需要允许轻记安装更新包。"
        }
    }

    fun check(manual: Boolean) {
        if (release != null || checking) return
        val now = System.currentTimeMillis()
        if (!manual && now - App.prefs.lastUpdateCheckMs in 0 until AUTO_CHECK_INTERVAL) return
        App.prefs.lastUpdateCheckMs = now
        checking = true
        if (manual) notify("正在检查更新…")
        scope.launch {
            try {
                release = AppUpdateClient.check()
                if (manual && release == null) notify("当前已是最新的安卓正式版。")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) notify("暂时连不上 GitHub，请稍后再试。")
            } finally {
                checking = false
            }
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) check(manual = false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(manualChecks) {
        if (manualChecks != handledChecks) {
            handledChecks = manualChecks
            check(manual = true)
        }
    }

    val update = release ?: return
    val downloading = downloadJob != null
    AlertDialog(
        onDismissRequest = {
            if (!downloading && !waitingForPermission) {
                release = null
                error = null
            }
        },
        title = { Text("轻记 ${update.version} 可以更新了") },
        text = {
            if (downloading) {
                val percent by downloadProgress.collectAsStateWithLifecycle()
                DownloadProgress(percent)
            } else {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    Text(error ?: update.notes.take(1800).ifBlank { "从 GitHub 下载更新，由安卓系统确认安装。" })
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !waitingForPermission,
                onClick = {
                    if (downloading) downloadJob?.cancel()
                    else {
                        release = null
                        error = null
                    }
                }
            ) { Text(if (downloading) "取消下载" else "稍后") }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading && !waitingForPermission,
                onClick = {
                    if (context.packageManager.canRequestPackageInstalls()) {
                        download(update)
                    } else {
                        try {
                            waitingForPermission = true
                            allowInstall.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                            )
                        } catch (_: Exception) {
                            waitingForPermission = false
                            error = "无法打开安装权限设置，请在系统设置里允许轻记安装应用。"
                        }
                    }
                }
            ) { Text("下载更新") }
        },
        containerColor = C.surface
    )
}

@Composable
private fun DownloadProgress(percent: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = if (percent == 100) "正在校验更新包…" else "正在下载更新…",
                modifier = Modifier.weight(1f)
            )
            Text("$percent%", color = C.accent)
        }
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = C.accent,
            trackColor = C.lineSoft
        )
    }
}
