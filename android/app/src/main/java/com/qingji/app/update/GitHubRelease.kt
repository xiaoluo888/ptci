package com.qingji.app.update

private const val REPOSITORY = "xiaoluo888/ptci"
internal const val RELEASES_API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=30"

internal data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, ReleaseVersion::major, ReleaseVersion::minor, ReleaseVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val format = Regex("v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")

        fun parse(value: String): ReleaseVersion? {
            val match = format.matchEntire(value) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            return ReleaseVersion(major, minor, patch)
        }
    }
}

internal data class GitHubRelease(
    val version: ReleaseVersion,
    val notes: String,
    val downloadUrl: String,
    val size: Long,
    val sha256: String?
) {
    companion object {
        private val digestFormat = Regex("sha256:([a-fA-F0-9]{64})")
        private const val MAX_APK_BYTES = 150L * 1024 * 1024

        fun fromAsset(
            tag: String,
            notes: String,
            assetName: String,
            url: String,
            size: Long,
            digest: String
        ): GitHubRelease? {
            val version = ReleaseVersion.parse(tag) ?: return null
            val expectedName = "qingji-$version.apk"
            val expectedUrl = "https://github.com/$REPOSITORY/releases/download/$tag/$expectedName"
            if (assetName != expectedName || url != expectedUrl || size !in 1..MAX_APK_BYTES) return null
            val sha256 = digestFormat.matchEntire(digest)?.groupValues?.get(1)
            if (digest.isNotEmpty() && sha256 == null) return null
            return GitHubRelease(version, notes, url, size, sha256)
        }
    }
}
