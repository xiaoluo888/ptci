package com.qingji.app.ui.chat

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qingji.app.App
import com.qingji.app.ai.AssistantError
import com.qingji.app.ai.VoiceInput
import com.qingji.app.ai.RealtimeVoice
import com.qingji.app.ui.theme.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal fun VoiceControl(onText: (String) -> Unit, onSettings: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val stop = remember { AtomicBoolean() }
    var job by remember { mutableStateOf<Job?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var uploading by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var allowed by remember { mutableStateOf(false) }
    val prefs = App.prefs
    val realtime = prefs.realtimeVoice
    var preview by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            error = "请在系统设置里允许轻记使用麦克风，也可以继续打字。"
        } else if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            seconds = if (realtime) -1 else 0
            preview = ""
            uploading = false
            stop.set(false)
            job = scope.launch {
                try {
                    val key = prefs.voiceKey()
                    val workspace = prefs.voiceWorkspace
                    val text = if (realtime) {
                        RealtimeVoice.transcribe(key, workspace, stop::get, { seconds = it }, { preview = it }, { uploading = true })
                    } else {
                        val wav = VoiceInput.record(stop::get, { seconds = it })
                        uploading = true
                        VoiceInput.transcribe(wav, key, workspace)
                    }
                    onText(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = (e as? AssistantError)?.message ?: if (uploading) "转写失败，请检查网络后重试。" else "无法录音，请检查麦克风权限。"
                } finally {
                    job = null
                }
            }
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) job?.cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            job?.cancel()
        }
    }
    fun start() = permission.launch(Manifest.permission.RECORD_AUDIO)
    IconButton(onClick = {
        when {
            prefs.voiceKey().isBlank() -> onSettings()
            allowed -> start()
            else -> prompt = true
        }
    }) { Icon(Icons.Rounded.Mic, "语音输入", tint = C.accent) }
    if (prompt) AlertDialog(
        onDismissRequest = { prompt = false },
        title = { Text("使用语音输入？") },
        text = {
            val timing = if (realtime) "录音时实时发送声音给阿里云百炼" else "录音完成或满 30 秒后发给阿里云百炼"
            Text("${timing}转写，可能产生费用。录音不保存，转写文字由你确认发送。")
        },
        confirmButton = { TextButton(onClick = { prompt = false; allowed = true; start() }) { Text("开始录音") } },
        dismissButton = { TextButton(onClick = { prompt = false }) { Text("取消") } }
    )
    if (job != null) AlertDialog(
        onDismissRequest = { job?.cancel() },
        title = { Text(if (uploading) "正在转成文字…" else if (seconds < 0) "正在连接百炼…" else "正在听…") },
        text = {
            if (uploading || seconds < 0) LinearProgressIndicator()
            else Text(
                preview.takeLast(80).let { if (it.isBlank()) "" else "$it\n" } +
                    "已录 $seconds 秒，最多 ${VoiceInput.MAX_SECONDS} 秒", fontSize = 14.sp
            )
        },
        confirmButton = { if (!uploading && seconds >= 0) TextButton(onClick = { stop.set(true) }) { Text("完成并转写") } },
        dismissButton = { TextButton(onClick = { job?.cancel() }) { Text("取消") } }
    )
    if (error.isNotEmpty()) AlertDialog(
        onDismissRequest = { error = "" }, text = { Text(error) },
        confirmButton = { TextButton(onClick = { error = "" }) { Text("知道了") } }
    )
}
