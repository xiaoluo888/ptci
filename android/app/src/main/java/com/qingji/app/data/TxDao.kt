package com.qingji.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TxDao {

    @Insert
    suspend fun insert(tx: Tx): Long

    @Update
    suspend fun update(tx: Tx)

    @Query("DELETE FROM tx WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tx")
    suspend fun clearAll()

    @Query("SELECT * FROM tx ORDER BY ts DESC LIMIT 400")
    fun recent(): Flow<List<Tx>>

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

    @Query(
        "SELECT category AS category, SUM(amountCents) AS total, COUNT(*) AS count " +
            "FROM tx WHERE income = 0 AND ts >= :from AND ts < :to " +
            "GROUP BY category ORDER BY total DESC"
    )
    fun byCategory(from: Long, to: Long): Flow<List<CategorySum>>

    @Query(
        "SELECT category AS category, SUM(amountCents) AS total, COUNT(*) AS count " +
            "FROM tx WHERE income = 0 AND ts >= :from AND ts < :to " +
            "GROUP BY category ORDER BY total DESC"
    )
    suspend fun byCategorySync(from: Long, to: Long): List<CategorySum>

    @Query("SELECT SUM(amountCents) FROM tx WHERE income = 0 AND ts >= :from AND ts < :to")
    suspend fun sumExpense(from: Long, to: Long): Long?
}
