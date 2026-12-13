package com.qingji.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseTest {
    private val url = "https://github.com/xiaoluo888/ptci/releases/download/v1.10.0/qingji-1.10.0.apk"

    @Test
    fun ordersNumericVersionsAndRejectsOtherTags() {
        val current = checkNotNull(ReleaseVersion.parse("1.2.2"))
        assertTrue(checkNotNull(ReleaseVersion.parse("v1.10.0")) > current)
        assertEquals(current, ReleaseVersion.parse("v1.2.2"))
        assertNull(ReleaseVersion.parse("ios/v1.10.0"))
        assertNull(ReleaseVersion.parse("v1.10.0-DEV"))
        assertNull(ReleaseVersion.parse("v9999999999.0.0"))
    }

    @Test
    fun acceptsOnlyMatchingOfficialAssets() {
        val hash = "ab".repeat(32)
        val release = GitHubRelease.fromAsset("v1.10.0", "更新说明", "qingji-1.10.0.apk", url, 10, "sha256:$hash")
        assertNotNull(release)
        assertEquals(hash, release?.sha256)
        assertNull(GitHubRelease.fromAsset("v1.10.0", "", "app-dev.apk", url, 10, ""))
        assertNull(GitHubRelease.fromAsset("v1.10.0", "", "qingji-1.10.0.apk", url.replace("ptci", "other"), 10, ""))
        assertNull(GitHubRelease.fromAsset("v1.10.0", "", "qingji-1.10.0.apk", url, 10, "invalid"))
    }
}
