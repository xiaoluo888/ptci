package com.qingji.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.qingji.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal object AppUpdateClient {
    val enabled: Boolean get() = BuildConfig.BUILD_TYPE == "release"

    suspend fun check(): GitHubRelease? = withContext(Dispatchers.IO) {
        val current = checkNotNull(ReleaseVersion.parse(BuildConfig.VERSION_NAME))
        val releases = fetch(RELEASES_API, "application/vnd.github+json") { stream ->
            JSONArray(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }
        var newest: GitHubRelease? = null
        for (index in 0 until releases.length()) {
            val release = releases.getJSONObject(index)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val tag = release.optString("tag_name")
            val version = ReleaseVersion.parse(tag) ?: continue
            if (version <= current || newest?.let { version <= it.version } == true) continue
            val assets = release.optJSONArray("assets") ?: continue
            for (assetIndex in 0 until assets.length()) {
                val asset = assets.getJSONObject(assetIndex)
                if (asset.optString("state") != "uploaded") continue
                val candidate = GitHubRelease.fromAsset(
                    tag = tag,
                    notes = if (release.isNull("body")) "" else release.optString("body").trim(),
                    assetName = asset.optString("name"),
                    url = asset.optString("browser_download_url"),
                    size = asset.optLong("size"),
                    digest = if (asset.isNull("digest")) "" else asset.optString("digest")
                )
                if (candidate != null) {
                    newest = candidate
                    break
                }
            }
        }
        newest
    }

    suspend fun download(
        context: Context,
        release: GitHubRelease,
        onProgress: (percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建更新目录。")
        val pending = File.createTempFile("update-", ".apk", dir)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            fetch(release.downloadUrl, "application/octet-stream") { stream ->
                var total = 0L
                var reportedPercent = 0
                pending.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        ensureActive()
                        val count = stream.read(buffer)
                        if (count == -1) break
                        total += count
                        if (total > release.size) throw IOException("更新包大小与发布信息不一致。")
                        output.write(buffer, 0, count)
                        hash.update(buffer, 0, count)
                        val percent = (total * 100 / release.size).toInt()
                        if (percent > reportedPercent && percent < 100) {
                            reportedPercent = percent
                            onProgress(percent)
                        }
                    }
                }
                if (total != release.size) throw IOException("更新包没有下载完整，请重试。")
            }
            ensureActive()
            onProgress(100)
            val actualHash = hash.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && !actualHash.equals(release.sha256, ignoreCase = true)) {
                throw IOException("更新包校验失败，请重新下载。")
            }
            verifyApk(context, pending, release)
            val apk = File(dir, "qingji-${release.version}.apk")
            if (!pending.renameTo(apk)) throw IOException("无法保存更新包。")
            dir.listFiles()?.filter { it.extension == "apk" && it != apk }?.forEach { it.delete() }
            apk
        } finally {
            pending.delete()
        }
    }

    fun installer(context: Context, apk: File): Intent = Intent(Intent.ACTION_VIEW).apply {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(context: Context, file: File, release: GitHubRelease) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags)
            ?: throw IOException("下载的文件无法作为安卓更新包打开。")
        if (archive.packageName != context.packageName || ReleaseVersion.parse(archive.versionName.orEmpty()) != release.version) {
            throw IOException("更新包的应用或版本与发布信息不一致。")
        }
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw IOException("更新包的版本号没有高于当前安装。")
        }
        val signers = installed.signers()
        if (signers.isEmpty() || signers != archive.signers()) throw IOException("更新包的签名与当前安装不一致。")
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners.orEmpty().toSet()
    } else signatures.orEmpty().toSet()

    private inline fun <T> fetch(url: String, mimeType: String, read: (InputStream) -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", mimeType)
            if (connection.responseCode != 200) throw IOException("GitHub 返回 ${connection.responseCode}，请稍后再试。")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }
}
