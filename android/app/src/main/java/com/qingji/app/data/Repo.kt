package com.qingji.app.data

import kotlinx.coroutines.flow.Flow

class Repo(private val dao: TxDao) {

    fun recent(): Flow<List<Tx>> = dao.recent()

    fun range(from: Long, to: Long): Flow<List<Tx>> = dao.range(from, to)

    fun byCategory(from: Long, to: Long): Flow<List<CategorySum>> = dao.byCategory(from, to)

    /**
     * 入账。默认查重：同一个身份已经存在就返回 -1，由界面去问用户要不要再记一笔。
     * [allowDuplicate] 为 true 时跳过查重——用户看过提示、明确选择「仍然记一笔」才走到这里。
     */
    suspend fun add(tx: Tx, allowDuplicate: Boolean = false): Long {
        if (!allowDuplicate && tx.fingerprint.isNotEmpty() && dao.countFingerprint(tx.fingerprint) > 0) {
            return -1L
        }
        return dao.insert(tx)
    }

    suspend fun findByFingerprint(fp: String): Tx? =
        if (fp.isEmpty()) null else dao.findByFingerprint(fp)

    /**
     * 查这一笔是不是已经记过。
     *
     * 先按身份（fingerprint）查；查不到再按「同方向 + 同金额 + 同一秒」兜一次——
     * 升级前记下的账没有 v2 身份，但交易时间是一样的，靠这个也能认出来。
     * 用户升级后第一次重扫同一张截图不会凭空多出一笔。
     */
    suspend fun findDuplicate(fp: String, cents: Long, income: Boolean, ts: Long?): Tx? {
        findByFingerprint(fp)?.let { return it }
        if (ts == null || ts <= 0L) return null
        return dao.findSameAmountAt(cents, income, ts)
    }

    suspend fun remove(id: Long) = dao.deleteById(id)

    suspend fun update(tx: Tx) = dao.update(tx)

    suspend fun clear() = dao.clearAll()

    suspend fun allSync(): List<Tx> = dao.allSync()

    suspend fun sum(from: Long, to: Long): Long = dao.sumExpense(from, to) ?: 0L
}
