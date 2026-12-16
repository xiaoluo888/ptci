package com.qingji.app.data

import androidx.room.Dao
import androidx.room.OnConflictStrategy
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TxDao {

    @Insert
    suspend fun insert(tx: Tx): Long

    @Update
    suspend fun update(tx: Tx): Int

    @Query("SELECT * FROM tx WHERE id = :id")
    suspend fun byId(id: Long): Tx?

    @Query("UPDATE tx SET assistantTags = :tags WHERE id = :id")
    suspend fun setTags(id: Long, tags: String): Int

    @Query("SELECT * FROM merchant_tag ORDER BY merchant, topic")
    fun rules(): Flow<List<MerchantTag>>

    @Query("SELECT topic FROM merchant_tag WHERE merchant = :merchant ORDER BY topic")
    suspend fun topics(merchant: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addRule(rule: MerchantTag)

    @Delete
    suspend fun deleteRule(rule: MerchantTag)

    @Query("UPDATE tx SET merchantTags = :tags WHERE income = 0 AND trim(merchant) = :merchant AND trim(source) != :merchant")
    suspend fun applyMerchant(merchant: String, tags: String)

    @Transaction
    suspend fun removeRule(rule: MerchantTag) {
        deleteRule(rule)
        applyMerchant(rule.merchant, topics(rule.merchant).joinToString("\n"))
    }

    suspend fun withRules(tx: Tx): Tx {
        val tags = tx.ruleMerchant()?.let { topics(it).joinToString("\n") }.orEmpty()
        return tx.copy(merchantTags = tags)
    }

    @Transaction
    suspend fun insertWithRules(tx: Tx) = insert(withRules(tx))

    @Transaction
    suspend fun updateWithRules(tx: Tx) = update(withRules(tx))

    // 先验证用户看到的账单仍然存在且未被编辑，再一次性写入。不会触发商户分类学习。
    @Transaction
    suspend fun tagConfirmed(rows: List<Tx>, topic: String, includeMerchant: Boolean) {
        val changes = rows.map { snapshot ->
            val current = checkNotNull(byId(snapshot.id))
            check(current.copy(assistantTags = snapshot.assistantTags, merchantTags = snapshot.merchantTags) == snapshot)
            current to current.withTag(topic)
        }
        val merchants = if (includeMerchant) rows.map { requireNotNull(it.ruleMerchant()) }.distinct() else emptyList()
        for ((old, next) in changes) {
            if (old != next) check(setTags(old.id, next.assistantTags) == 1)
        }
        for (merchant in merchants) {
            addRule(MerchantTag(merchant, topic))
            applyMerchant(merchant, topics(merchant).joinToString("\n"))
        }
    }

    @Query("DELETE FROM tx WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tx")
    suspend fun clearTransactions()

    @Query("DELETE FROM merchant_tag")
    suspend fun clearRules()

    @Transaction
    suspend fun clearAll() {
        clearTransactions()
        clearRules()
    }

    @Query("SELECT * FROM tx WHERE ts >= :from AND ts < :to ORDER BY ts DESC")
    fun range(from: Long, to: Long): Flow<List<Tx>>

    @Query("SELECT * FROM tx")
    suspend fun allSync(): List<Tx>

    @Query("SELECT * FROM tx WHERE fingerprint = :fp ORDER BY ts DESC LIMIT 1")
    suspend fun findByFingerprint(fp: String): Tx?

    @Query(
        "SELECT * FROM tx WHERE amountCents = :cents AND income = :income " +
            "AND ts BETWEEN :start AND :end ORDER BY ts DESC"
    )
    suspend fun duplicateCandidates(cents: Long, income: Boolean, start: Long, end: Long): List<Tx>
}
