package com.qingji.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qingji.app.App
import com.qingji.app.ai.Answer
import com.qingji.app.ai.AssistantError
import com.qingji.app.ai.Breakdown
import com.qingji.app.ai.LedgerAgent
import com.qingji.app.ai.LedgerClient
import com.qingji.app.ai.LedgerQuery
import com.qingji.app.recognize.VisionModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 不把聊天内容或账单快照写进 Bundle。只保留当前进程最近的对话。 */
internal class ChatViewModel : ViewModel() {
    var turns by mutableStateOf(listOf<Answer>())
        private set
    var history by mutableStateOf(listOf<List<Answer>>())
        private set
    var draft by mutableStateOf("")
    var pending by mutableStateOf("")
        private set
    var partial by mutableStateOf<Answer?>(null)
        private set
    var error by mutableStateOf("")
        private set
    var authorized: VisionModel? = null
    private var job: Job? = null
    private val ledger = LedgerQuery { from, to -> App.repo.range(from, to).first() }

    fun review(answer: Answer, item: Breakdown, selected: Set<Long>) {
        // 防止连点，或把已打开的明细弹层提交到另一轮对话。保留输入框里的草稿。
        if (pending.isNotEmpty() || turns.lastOrNull() !== answer) return
        val result = answer.review(item, selected) ?: return
        turns = turns.takeLast(19) + result
        error = ""
    }

    fun send(model: VisionModel?) {
        val question = draft.trim()
        if (pending.isNotEmpty() || question.isEmpty()) return
        val client = model?.let {
            val key = App.prefs.apiKey(it)
            if (key.isBlank() || authorized != it) return
            LedgerClient(it, key, App.prefs.chatEffort(it))
        }
        val agent = LedgerAgent(ledger, if (client == null) null else client::complete)
        draft = ""
        pending = question
        error = ""
        val last = turns.lastOrNull()
        job = viewModelScope.launch {
            val active = this
            try {
                val result = withContext(Dispatchers.Default) {
                    agent.ask(question, last, LocalDate.now()) { progress ->
                        active.launch {
                            if (job == active.coroutineContext[Job] && pending.isNotEmpty()) partial = progress
                        }
                    }
                }
                turns = turns.takeLast(19) + result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                draft = question
                error = (e as? AssistantError)?.message ?: "暂时没能查到账单，请重试。"
            } finally {
                if (job == coroutineContext[Job]) {
                    pending = ""
                    partial = null
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        draft = pending.ifBlank { draft }
        pending = ""
        partial = null
    }

    fun switchTo(index: Int? = null) {
        stop()
        val next = index?.let { history[it] }.orEmpty()
        history = (listOf(turns).filter { it.isNotEmpty() } + history.filterIndexed { i, _ -> i != index }).take(5)
        turns = next
        draft = ""
        error = ""
    }

    fun clear() {
        switchTo()
        history = emptyList()
        authorized = null
    }
}
