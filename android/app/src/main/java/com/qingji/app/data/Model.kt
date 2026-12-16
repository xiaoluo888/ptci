package com.qingji.app.data

import androidx.room.ColumnInfo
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
    val auto: Boolean = true,
    @ColumnInfo(defaultValue = "''") val assistantTags: String = "",
    @ColumnInfo(defaultValue = "''") val merchantTags: String = ""
) {
    fun manualTags() = assistantTags.split('\n').filter(String::isNotEmpty)
    fun tags() = (manualTags() + merchantTags.split('\n').filter(String::isNotEmpty)).distinct()

    fun hasTag(topic: String): Boolean = (assistantTags.isNotEmpty() || merchantTags.isNotEmpty()) &&
        tags().any { it.equals(topic, ignoreCase = true) }

    fun ruleMerchant(): String? = merchant.trim(' ').takeIf {
        !income && it.isNotBlank() && it != source.trim(' ') && it !in setOf("微信", "支付宝", "微信支付", "未知商户")
    }

    fun withTag(topic: String): Tx {
        require(!income && topic.isNotBlank() && topic.length <= 60 && topic.none(Char::isISOControl))
        return if (manualTags().any { it.equals(topic, true) }) this else copy(assistantTags = (manualTags() + topic).joinToString("\n"))
    }
}

@Entity(tableName = "merchant_tag", primaryKeys = ["merchant", "topic"])
data class MerchantTag(val merchant: String, val topic: String)
