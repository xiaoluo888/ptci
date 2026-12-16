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
    var savingTags by mutableStateOf(false)
        private set
    var partial by mutableStateOf<Answer?>(null)
        private set
    var error by mutableStateOf("")
        private set
    var authorized: VisionModel? = null
    private var job: Job? = null
    private val ledger = LedgerQuery { from, to -> App.repo.range(from, to).first() }

    fun review(
        answer: Answer, item: Breakdown, selected: Set<Long>, reply: String? = null,
        includeMerchant: Boolean = false
    ) {
        // 只有来自用户的点击或明确答复能写标签。模型工具仍然只有只读查询能力。
        if (savingTags || pending.isNotEmpty() || turns.lastOrNull() !== answer) return
        val result = answer.review(item, selected, reply) ?: return
        val rows = item.uncertain.filter { it.id in selected }
        error = ""
        savingTags = true
        viewModelScope.launch {
            try {
                if (rows.isNotEmpty()) App.repo.tagConfirmed(rows, item.topic, includeMerchant)
                if (turns.lastOrNull() === answer) {
                    val message = when {
                        rows.isEmpty() -> "本次未计入这 ${item.uncertain.size} 笔，未添加标签。"
                        includeMerchant -> "已为「${rows.first().merchant}」的历史和未来支出添加「${item.topic}」标签，可在设置中取消规则。"
                        else -> "已给 ${rows.size} 笔账单添加「${item.topic}」标签。下次会直接计入，可在账单中移除。"
                    }
                    // 只刷新这条规则对应的主题，保留其余主题的补查结果。
                    val updated = if (includeMerchant) {
                        try {
                            val fresh = withContext(Dispatchers.Default) { ledger.execute(result.query) }
                            result.copy(results = result.results.zip(fresh) { old, new ->
                                if (old.current.topic == item.topic) new else old
                            })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = "标签已保存，但未能刷新统计，请重新查账。"
                            result
                        }
                    } else result
                    if (turns.lastOrNull() !== answer) return@launch
                    turns = turns.takeLast(19) + updated.copy(notice = message)
                    if (reply != null) draft = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "未能保存标签，账单可能已变化。请重新查账后再核对。"
            } finally {
                savingTags = false
            }
        }
    }

    fun send(model: VisionModel?) {
        val question = draft.trim()
        if (savingTags || pending.isNotEmpty() || question.isEmpty()) return
        val last = turns.lastOrNull()
        if (last != null && last.canConfirm) {
            val item = last.pendingReviews.single()
            if (last.confirmsAll(question)) return review(last, item, item.uncertain.map { it.id }.toSet(), question)
            if (last.declinesAll(question)) return review(last, item, emptySet(), question)
        }
        val client = model?.let {
            val key = App.prefs.apiKey(it)
            if (key.isBlank() || authorized != it) return
            LedgerClient(it, key, App.prefs.chatEffort(it))
        }
        val agent = LedgerAgent(ledger, if (client == null) null else client::complete)
        draft = ""
        pending = question
        error = ""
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
