package com.qingji.app.data

import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Repo(private val dao: TxDao) {
    private val insertLock = Mutex()

    fun recent(): Flow<List<Tx>> = dao.recent()

    fun range(from: Long, to: Long): Flow<List<Tx>> = dao.range(from, to)

    fun byCategory(from: Long, to: Long): Flow<List<CategorySum>> = dao.byCategory(from, to)

    /**
     * 入账。默认查重：同一个身份已经存在就返回 -1，由界面去问用户要不要再记一笔。
     * [allowDuplicate] 为 true 时跳过查重——用户看过提示、明确选择「仍然记一笔」才走到这里。
     */
    suspend fun add(
        tx: Tx,
        allowDuplicate: Boolean = false,
        onDuplicate: (Tx) -> Unit = {}
    ): Long = insertLock.withLock {
        val previous = if (allowDuplicate) null else findDuplicate(tx)
        if (previous != null) {
            onDuplicate(previous)
            return@withLock -1L
        }
        dao.insert(tx)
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

    suspend fun remove(id: Long) = dao.deleteById(id)

    suspend fun update(tx: Tx) = dao.update(tx)

    suspend fun clear() = dao.clearAll()

    suspend fun allSync(): List<Tx> = dao.allSync()

    suspend fun sum(from: Long, to: Long): Long = dao.sumExpense(from, to) ?: 0L
}
