package com.qingji.app.data

import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Repo(
    private val dao: TxDao,
    private val learnCategory: (String, String) -> Unit = { _, _ -> }
) {
    private val insertLock = Mutex()

    fun range(from: Long, to: Long): Flow<List<Tx>> = dao.range(from, to)

    /**
     * 入账。默认查重：同一个身份已经存在就返回 -1，由界面去问用户要不要再记一笔。
     * [allowDuplicate] 为 true 时跳过查重——用户看过提示、明确选择「仍然记一笔」才走到这里。
     */
    suspend fun add(
        tx: Tx,
        allowDuplicate: Boolean = false,
        userCategorized: Boolean = !tx.auto,
        onDuplicate: (Tx) -> Unit = {}
    ): Long = insertLock.withLock {
        val previous = if (allowDuplicate) null else findDuplicate(tx)
        if (previous != null) {
            onDuplicate(previous)
            return@withLock -1L
        }
        val id = dao.insertWithRules(tx)
        if (id > 0 && userCategorized) learnExpense(tx)
        id
    }

    suspend fun findDuplicate(tx: Tx): Tx? {
        if (tx.fingerprint.isNotEmpty()) {
            dao.findByFingerprint(tx.fingerprint)?.let { if (Dedup.matches(tx, it)) return it }
        }
        val window = Dedup.FALLBACK_WINDOW_MS
        val start = minOf(TimeUtil.startOfDay(tx.ts), tx.ts - window)
        val end = maxOf(TimeUtil.endOfDay(tx.ts) - 1, tx.ts + window)
        return dao.duplicateCandidates(tx.amountCents, tx.income, start, end)
            .firstOrNull { Dedup.matches(tx, it) }
    }

    fun merchantRules() = dao.rules()

    suspend fun removeRule(rule: MerchantTag) = dao.removeRule(rule)

    suspend fun tagConfirmed(rows: List<Tx>, topic: String, includeMerchant: Boolean = false) {
        require(rows.isNotEmpty() && rows.all { it.id > 0 && !it.income })
        if (includeMerchant) require(rows.map { it.ruleMerchant() }.distinct().singleOrNull() != null)
        dao.tagConfirmed(rows, topic, includeMerchant)
    }

    suspend fun remove(id: Long) = dao.deleteById(id)

    suspend fun update(tx: Tx) {
        if (dao.updateWithRules(tx) > 0) learnExpense(tx)
    }

    // 只在写入成功后学习。收入有独立分类，不能覆盖同一商户的支出偏好。
    private fun learnExpense(tx: Tx) {
        if (!tx.income && tx.merchant.isNotBlank() && tx.merchant != tx.source) {
            learnCategory(tx.merchant, tx.category)
        }
    }

    suspend fun clear() = dao.clearAll()

    suspend fun allSync(): List<Tx> = dao.allSync()
}
