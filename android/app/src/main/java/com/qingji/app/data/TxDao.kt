package com.qingji.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TxDao {

    @Insert
    suspend fun insert(tx: Tx): Long

    @Update
    suspend fun update(tx: Tx): Int

    @Query("DELETE FROM tx WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tx")
    suspend fun clearAll()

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
