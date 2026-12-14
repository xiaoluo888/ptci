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
        override suspend fun deleteById(id: Long) = error("unused")
        override suspend fun clearAll() = error("unused")
        override fun range(from: Long, to: Long) = error("unused")
        override suspend fun allSync() = error("unused")
    }) { merchant, category -> learned.add(merchant to category) }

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
