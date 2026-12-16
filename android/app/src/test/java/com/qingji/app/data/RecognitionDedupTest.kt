package com.qingji.app.data

import com.qingji.app.parse.PayParser
import com.qingji.app.recognize.ExtractedPayment
import com.qingji.app.recognize.PaymentKind
import com.qingji.app.recognize.VisionMapping
import com.qingji.app.util.TimeUtil
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionDedupTest {
    private val boundary = 1_800_000_000_000L
    private val rows = mutableListOf<Tx>()
    private val learned = mutableListOf<Pair<String, String>>()
    private val repo = Repo(object : TxDao {
        override suspend fun insert(tx: Tx): Long {
            yield()
            rows.add(tx)
            return rows.size.toLong()
        }

        override suspend fun findByFingerprint(fp: String) = rows.lastOrNull { it.fingerprint == fp }

        override suspend fun duplicateCandidates(cents: Long, income: Boolean, start: Long, end: Long) =
            rows.filter { it.amountCents == cents && it.income == income && it.ts in start..end }

        override suspend fun update(tx: Tx): Int {
            val index = rows.indexOfFirst { it.id == tx.id }
            if (index < 0) return 0
            rows[index] = tx
            return 1
        }
        override suspend fun byId(id: Long) = rows.singleOrNull { it.id == id }
        override suspend fun setTags(id: Long, tags: String) = update(requireNotNull(byId(id)).copy(assistantTags = tags))
        override suspend fun deleteById(id: Long) = error("unused")
        private val tags = mutableSetOf<MerchantTag>()
        override fun rules() = kotlinx.coroutines.flow.flowOf(tags.toList())
        override suspend fun topics(merchant: String) = tags.filter { it.merchant == merchant }.map { it.topic }.sorted()
        override suspend fun addRule(rule: MerchantTag) { tags.add(rule) }
        override suspend fun deleteRule(rule: MerchantTag) { tags.remove(rule) }
        override suspend fun applyMerchant(merchant: String, tags: String) {
            rows.replaceAll { if (it.ruleMerchant() == merchant) it.copy(merchantTags = tags) else it }
        }
        override suspend fun clearTransactions() = rows.clear()
        override suspend fun clearRules() = tags.clear()
        override fun range(from: Long, to: Long) = error("unused")
        override suspend fun allSync() = error("unused")
    }) { merchant, category -> learned.add(merchant to category) }

    @Test fun `确认标签只写选中的历史账单 重复添加不覆盖其他标签也不学习商户分类`() = runBlocking {
        val a = Tx(1, 450, merchant = "天府通", note = "备注", category = "交通")
        val b = a.copy(id = 2)
        rows.addAll(listOf(a, b))
        repo.tagConfirmed(listOf(a), "地铁")
        repo.tagConfirmed(listOf(a), "地铁")
        repo.tagConfirmed(listOf(a), "通勤")
        assertEquals(a.copy(assistantTags = "地铁\n通勤"), rows.first())
        assertEquals(b, rows.last())
        assertTrue(learned.isEmpty())
    }

    @Test fun `删除或修改过的快照不能批量打标签 不得误写收入或非法标签`() = runBlocking {
        val a = Tx(1, 450, merchant = "天府通")
        val b = a.copy(id = 2)
        val changed = b.copy(amountCents = 900)
        val income = a.copy(id = 3, income = true)
        rows.addAll(listOf(a, changed, income))
        assertTrue(runCatching { repo.tagConfirmed(listOf(a, b), "地铁") }.isFailure)
        assertTrue(runCatching { repo.tagConfirmed(listOf(a, a.copy(id = 4)), "地铁") }.isFailure)
        assertTrue(runCatching { repo.tagConfirmed(listOf(income), "地铁") }.isFailure)
        assertTrue(runCatching { repo.tagConfirmed(listOf(a), "地铁\n其他") }.isFailure)
        assertEquals(listOf(a, changed, income), rows)
    }

    @Test fun `可选规则只匹配同名商户历史和未来支出 取消后保留手动标签`() = runBlocking {
        val a = Tx(1, 450, merchant = "天府通", category = "交通")
        val b = a.copy(id = 2, ts = a.ts - 999999L)
        rows.addAll(listOf(a, b, a.copy(id = 3, merchant = "天府通超市"), a.copy(id = 4, income = true)))
        repo.tagConfirmed(listOf(a), "地铁", true)
        assertEquals(listOf(1L, 2L), rows.filter { it.hasTag("地铁") }.map { it.id })
        repo.add(a.copy(id = 5, amountCents = 888), allowDuplicate = true)
        assertTrue(rows.last().hasTag("地铁"))
        assertEquals("交通", rows.last().category)
        repo.update(rows.last().copy(merchant = "另一家"))
        assertTrue(rows.last().tags().isEmpty())
        repo.removeRule(MerchantTag("天府通", "地铁"))
        assertEquals(listOf(1L), rows.filter { it.hasTag("地铁") }.map { it.id })
        repo.add(a.copy(id = 6), allowDuplicate = true)
        assertFalse(rows.last().hasTag("地铁"))
    }

    @Test fun `商户为空不能启用规则 清空账本时清空规则`() = runBlocking {
        val blank = Tx(1, 450)
        val tx = blank.copy(id = 2, merchant = "天府通")
        rows.addAll(listOf(blank, tx))
        assertTrue(runCatching { repo.tagConfirmed(listOf(blank), "地铁", true) }.isFailure)
        assertEquals(blank, rows.first())
        repo.tagConfirmed(listOf(tx), "地铁", true)
        repo.clear()
        repo.add(tx)
        assertTrue(rows.single().tags().isEmpty())
    }

    private fun scan(now: Long, paidAt: String? = null, merchant: String = "咖啡店"): Tx {
        val payment = ExtractedPayment(PaymentKind.Expense, 500, merchant, paidAt, "餐饮")
        return VisionMapping.toRecognized(payment, now)!!.toTxOrNull(now = now)!!
    }

    @Test
    fun `相册和分享没读到交易时间时隔几秒再识别提醒且默认不保存`() = runBlocking {
        val first = scan(boundary)
        val again = scan(boundary + 5000L)
        assertEquals(1L, repo.add(first))
        assertEquals(first, repo.findDuplicate(again))
        var warned: Tx? = null
        assertEquals(-1L, repo.add(again) { warned = it })
        assertEquals(first, warned)
        assertEquals(1, rows.size)
        assertEquals(2L, repo.add(again, allowDuplicate = true))
    }

    @Test
    fun `悬浮球和相册跨半小时分界按实际间隔查重`() = runBlocking {
        val result = PayParser.Result(500, false, "咖 啡店", "餐饮", "微信", 90)
        val first = result.toTx(boundary - 60_000L)
        assertTrue(first.auto)
        assertEquals("微信", first.source)
        repo.add(first)
        assertEquals(first, repo.findDuplicate(scan(boundary + 60_000L)))
        assertEquals(first, repo.findDuplicate(scan(first.ts + Dedup.FALLBACK_WINDOW_MS)))
        assertNull(repo.findDuplicate(scan(first.ts + Dedup.FALLBACK_WINDOW_MS + 1)))
        assertNull(repo.findDuplicate(scan(boundary, merchant = "水果店")))
    }

    @Test
    fun `交易时间明确时隔天重扫提醒但同额同店差一秒不提醒`() = runBlocking {
        val first = scan(boundary, "2026-12-10 13:30:00")
        repo.add(first)
        assertEquals(first, repo.findDuplicate(scan(boundary + 86_400_000L, "2026-12-10 13:30:00")))
        assertNull(repo.findDuplicate(scan(boundary, "2026-12-10 13:30:01")))
    }

    @Test
    fun `只有一次读到交易时间时两种识别顺序都能提醒`() = runBlocking {
        val exact = scan(boundary, "2026-12-10 13:30:00")
        val missing = scan(exact.ts + 5000L)
        repo.add(exact)
        assertEquals(exact, repo.findDuplicate(missing))
        rows.clear()
        repo.add(missing)
        assertEquals(missing, repo.findDuplicate(exact))
    }

    @Test
    fun `并发保存同一识别结果只写一笔另一次提醒`() = runBlocking {
        val draft = scan(boundary)
        val warnings = mutableListOf<Tx>()
        val ids = List(2) { async { repo.add(draft) { warnings.add(it) } } }.awaitAll()
        assertEquals(listOf(draft), rows)
        assertEquals(listOf(draft), warnings)
        assertTrue(ids.contains(-1L))
    }

    @Test
    fun skipDuplicateDoesNotTeachMerchantUntilConfirmed() = runBlocking {
        val first = scan(boundary)
        repo.add(first)
        val changed = first.copy(category = "购物")
        assertEquals(-1L, repo.add(changed))
        assertEquals(listOf("咖啡店" to "餐饮"), learned)
        repo.add(changed, allowDuplicate = true)
        assertEquals(listOf("咖啡店" to "餐饮", "咖啡店" to "购物"), learned)
    }

    @Test
    fun onlyExplicitExpenseCategoriesAreLearned() = runBlocking {
        val tx = scan(boundary).copy(auto = true)
        repo.add(tx)
        repo.add(tx.copy(income = true, category = "退款", auto = false))
        repo.add(tx.copy(merchant = tx.source), userCategorized = true)
        repo.update(tx.copy(id = 1234))
        assertTrue(learned.isEmpty())
        repo.add(tx.copy(category = "日用"), allowDuplicate = true, userCategorized = true)
        repo.update(tx.copy(category = "购物"))
        assertEquals(listOf("咖啡店" to "日用", "咖啡店" to "购物"), learned)
    }

    @Test
    fun screenshotOriginsShareIdentityAndKeepSource() {
        for (date in listOf(null, "2026-11-15", "2026-11-15 08:10:25")) {
            val payment = ExtractedPayment(PaymentKind.Expense, 600, "咖啡店", date, "餐饮", 100)
            val result = VisionMapping.toRecognized(payment, boundary)!!
            val album = result.toTxOrNull(now = boundary)!!
            val bubble = result.toTxOrNull("微信支付", auto = true, now = boundary)!!
            assertEquals(500L, album.amountCents)
            assertEquals("截图", album.source)
            assertEquals(false, album.auto)
            assertEquals(album.copy(source = "微信支付", auto = true), bubble)
        }
    }

    @Test
    fun internalTransfersNeverBecomeTransactions() {
        for (amount in listOf(0L, 500L)) {
            val payment = ExtractedPayment(PaymentKind.InternalTransfer, amount, null, null, null)
            val result = VisionMapping.toRecognized(payment, boundary)!!
            assertNull(result.toTxOrNull())
            assertNull(result.toTxOrNull("支付宝", auto = true))
        }
    }

    private val fifteenth = VisionMapping.parseTime("2026-11-15 08:10:25")!!
    private val monthEnd = VisionMapping.parseTime("2026-11-30 22:40:00")!!

    @Test
    fun `月底手动补记十五号的账按所选日期查全天且未确认不入账`() = runBlocking {
        val first = scan(fifteenth, "2026-11-15 08:10:25", "A 商户")
        repo.add(first)
        val manual = Tx(amountCents = 500, merchant = "a商户", source = "手动", auto = false,
            ts = TimeUtil.withDate(fifteenth, monthEnd))
        var warned: Tx? = null
        assertEquals(-1L, repo.add(manual) { warned = it })
        assertEquals(first, warned)
        assertEquals(listOf(first), rows)
        assertNull(repo.findDuplicate(manual.copy(ts = monthEnd)))
        assertNull(repo.findDuplicate(manual.copy(merchant = "B商户")))
        assertNull(repo.findDuplicate(manual.copy(income = true)))
        assertNull(repo.findDuplicate(manual.copy(amountCents = 501)))
        assertEquals(2L, repo.add(manual, allowDuplicate = true))
    }

    @Test
    fun `旧版无指纹手动账也能被月底的完整截图和只有日期的截图查到`() = runBlocking {
        val old = Tx(amountCents = 500, merchant = "咖啡店", ts = fifteenth, auto = false)
        repo.add(old)
        assertEquals(old, repo.findDuplicate(scan(monthEnd, "2026-11-15 18:30:10")))
        val dateOnly = scan(monthEnd, "2026-11-15")
        assertEquals(TimeUtil.dateOf(fifteenth), TimeUtil.dateOf(dateOnly.ts))
        assertEquals(old, repo.findDuplicate(dateOnly))
        assertNull(repo.findDuplicate(scan(monthEnd, "2026-11-16")))
        assertNull(repo.findDuplicate(scan(monthEnd, "11月15日")))
    }

    @Test
    fun `月底将缺时间的截图改选到十五号按新日期提醒`() = runBlocking {
        val old = scan(fifteenth, "2026-11-15 08:10:25")
        repo.add(old)
        val missing = scan(monthEnd)
        assertNull(repo.findDuplicate(missing))
        val corrected = Dedup.afterEdit(missing, missing.copy(ts = TimeUtil.withDate(fifteenth, monthEnd)))
        assertEquals(old, repo.findDuplicate(corrected))
        assertNull(repo.findDuplicate(Dedup.afterEdit(corrected, corrected.copy(amountCents = 900))))
    }

    @Test
    fun `月底重扫只有日期的账不会跨日或跨月匹配`() = runBlocking {
        val old = scan(fifteenth, "2026-11-15")
        repo.add(old)
        assertEquals(old, repo.findDuplicate(scan(monthEnd, "2026-11-15 23:59:59")))
        assertNull(repo.findDuplicate(scan(monthEnd, "2026-11-16 00:00:00")))
        assertNull(repo.findDuplicate(scan(monthEnd, "2026-10-15")))
    }
}
