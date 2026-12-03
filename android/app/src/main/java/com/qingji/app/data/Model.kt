package com.qingji.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tx",
    indices = [Index(value = ["fingerprint"]), Index(value = ["ts"])]
)
data class Tx(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amountCents: Long,
    val income: Boolean = false,
    val merchant: String = "",
    val category: String = "其他",
    val note: String = "",
    val source: String = "",
    val ts: Long = System.currentTimeMillis(),
    val fingerprint: String = "",
    val auto: Boolean = true
)

data class CategorySum(
    val category: String,
    val total: Long,
    val count: Int
)
