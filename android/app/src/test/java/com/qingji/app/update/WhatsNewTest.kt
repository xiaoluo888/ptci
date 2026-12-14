package com.qingji.app.update

import com.qingji.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {
    @Test fun `升级前没有已读记录时按安装历史区分新装和覆盖升级`() {
        assertFalse(WhatsNew.shouldShow(13, 0) { false })
        assertTrue(WhatsNew.shouldShow(13, 0) { true })
    }

    @Test fun `已展示过的版本重启或重复安装都不再提示`() {
        assertFalse(WhatsNew.shouldShow(13, 13) { error("已有记录，无需查安装时间") })
        assertFalse(WhatsNew.shouldShow(12, 13) { true })
    }

    @Test fun `继续升级和跨版本升级都展示本次更新`() {
        assertTrue(WhatsNew.shouldShow(14, 13) { false })
        assertTrue(WhatsNew.shouldShow(16, 13) { false })
    }

    @Test fun `安装包内的更新说明与版本同步`() {
        assertEquals(BuildConfig.VERSION_NAME.removeSuffix("-DEV"), WhatsNew.version)
        assertTrue(WhatsNew.highlights.isNotEmpty())
        assertTrue(WhatsNew.highlights.all { it.isNotBlank() })
    }
}
