package com.qingji.app.data

import kotlinx.coroutines.flow.Flow

class Repo(private val dao: TxDao) {

    fun recent(): Flow<List<Tx>> = dao.recent()

    fun range(from: Long, to: Long): Flow<List<Tx>> = dao.range(from, to)

    fun byCategory(from: Long, to: Long): Flow<List<CategorySum>> = dao.byCategory(from, to)

    suspend fun add(tx: Tx): Long {
        if (tx.fingerprint.isNotEmpty()) {
            val dup = dao.countFingerprint(tx.fingerprint, tx.ts - 5 * 60_000L)
            if (dup > 0) return -1L
        }
        return dao.insert(tx)
    }

    suspend fun remove(id: Long) = dao.deleteById(id)

    suspend fun update(tx: Tx) = dao.update(tx)

    suspend fun clear() = dao.clearAll()

    suspend fun allSync(): List<Tx> = dao.allSync()

    suspend fun sum(from: Long, to: Long): Long = dao.sumExpense(from, to) ?: 0L
}
