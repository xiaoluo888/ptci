package com.qingji.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 查重规则。核心是「同一笔交易无论什么时候再记一遍，身份都必须一样」，
 * 而「同额同店的两笔不同消费，身份必须不一样」。
 */
class DedupTest {

    private val orderAt = 1_800_000_000_000L // 截图上的交易时间
    private val later = orderAt + 6 * 3600_000L // 六小时后再记一次

    @Test
    fun `同一笔订单隔几小时再记，身份不变`() {
        val first = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        val again = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = later)
        assertEquals(first, again)
    }

    @Test
    fun `同额同店但交易时间不同，算两笔`() {
        val morning = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        val evening = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt + 3600_000L, now = later)
        assertNotEquals(morning, evening)
    }

    @Test
    fun `商户名带空格和大小写差异，仍算同一笔`() {
        val a = Dedup.identity(1299, "Starbucks  Coffee", income = false, paidAt = orderAt, now = orderAt)
        val b = Dedup.identity(1299, " starbucks coffee ", income = false, paidAt = orderAt, now = orderAt)
        assertEquals(a, b)
    }

    @Test
    fun `金额不同不算同一笔`() {
        val a = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        val b = Dedup.identity(401, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        assertNotEquals(a, b)
    }

    @Test
    fun `收支方向不同不算同一笔`() {
        val out = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        val incoming = Dedup.identity(400, "泡沫", income = true, paidAt = orderAt, now = orderAt)
        assertNotEquals(out, incoming)
    }

    @Test
    fun `认不出交易时间时，同一窗口内算同一笔`() {
        val a = Dedup.identity(400, "泡沫", income = false, paidAt = null, now = orderAt)
        val b = Dedup.identity(400, "泡沫", income = false, paidAt = null, now = orderAt + 5 * 60_000L)
        assertEquals(a, b)
    }

    @Test
    fun `认不出交易时间时，隔得久了就不算同一笔`() {
        val a = Dedup.identity(400, "泡沫", income = false, paidAt = null, now = orderAt)
        val b = Dedup.identity(
            400, "泡沫", income = false, paidAt = null,
            now = orderAt + Dedup.FALLBACK_WINDOW_MS + 60_000L
        )
        assertNotEquals(a, b)
    }

    @Test
    fun `新指纹与老版本格式不会互相撞上`() {
        // 老版本是 "400|<hash>|1799999"，没有 v2 前缀
        val fresh = Dedup.identity(400, "泡沫", income = false, paidAt = orderAt, now = orderAt)
        assert(fresh.startsWith("v2|"))
    }
}
