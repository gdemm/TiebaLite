package com.huanchengfly.tieba.post.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.huanchengfly.tieba.post.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 应用内更新：检查 gdemm/TiebaLite 最新 release（Atom 源，无 GitHub API 限流），
 * 应用内下载 APK 并拉起系统安装器，不再让用户手动去 GitHub 下载。
 */
object AppUpdater {
    data class Release(
        val tag: String,
        val version: String,
        val notes: String,
        val apkUrl: String,
    )

    // bf 手机到 GitHub 不通（下载 404），更新检查+下载走 xibu 镜像
    // （与 SkyPulse APK 同一 GitHub Pages 域名，手机可达）；GitHub Atom 作兜底
    private const val MIRROR_LATEST_URL = "https://xibu.mokaa.ccwu.cc/tieba/latest.json"
    private const val FEED_URL = "https://github.com/gdemm/TiebaLite/releases.atom"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** 当前版本如 4.0.0-beta.6+bd21bfc，取 beta 号比较；正式版 beta 号视为无穷大。 */
    private fun versionKey(version: String): List<Int> {
        val clean = version.removePrefix("v").substringBefore("+")
        val base = clean.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
        val beta = Regex("""beta\.(\d+)""").find(clean)?.groupValues?.get(1)?.toIntOrNull()
        return base + listOf(beta ?: Int.MAX_VALUE)
    }

    fun isNewer(remoteVersion: String, currentVersion: String = BuildConfig.VERSION_NAME): Boolean {
        val remote = versionKey(remoteVersion)
        val current = versionKey(currentVersion)
        for (i in 0 until maxOf(remote.size, current.size)) {
            val r = remote.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    suspend fun checkLatest(): Release? = withContext(Dispatchers.IO) {
        val mirror = runCatching {
            val mirrorRequest = Request.Builder()
                .url(MIRROR_LATEST_URL)
                .header("User-Agent", "TiebaLite/${BuildConfig.VERSION_NAME}")
                .build()
            client.newCall(mirrorRequest).execute().use { response ->
                if (response.isSuccessful) {
                    response.body?.string()?.takeIf { it.isNotBlank() }?.let { parseMirror(it) }
                } else null
            }
        }.getOrNull()
        if (mirror != null) return@withContext mirror
        val request = Request.Builder()
            .url(FEED_URL)
            .header("User-Agent", "TiebaLite/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val body = response.body?.string() ?: return@withContext null
            parseFeed(body)
        }
    }

    internal fun parseMirror(json: String): Release? {
        val version = Regex("\"version\"\\\s*:\\\s*\"([^\"]+)\"")
            .find(json)?.groupValues?.get(1) ?: return null
        val url = Regex("\"url\"\\\s*:\\\s*\"([^\"]+)\"")
            .find(json)?.groupValues?.get(1) ?: return null
        val notes = Regex("\"notes\"\\\s*:\\\s*\"([^\"]*)\"")
            .find(json)?.groupValues?.get(1).orEmpty()
        return Release(tag = "v$version", version = version, notes = notes, apkUrl = url)
    }

    internal fun parseFeed(xml: String): Release? {
        // 取第一个 entry 的 tag / 标题 / 说明
        val entry = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: return null
        val tag = Regex("""/(v[\d.]+(?:-beta\.\d+)?)</id>""")
            .find(entry)?.groupValues?.get(1) ?: return null
        val version = tag.removePrefix("v")
        val notesRaw = Regex("""<content[^>]*>(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
            .find(entry)?.groupValues?.get(1).orEmpty()
        val notes = notesRaw
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .replace(Regex("<[^>]+>"), "")
            .trim()
        return Release(
            tag = tag,
            version = version,
            notes = notes,
            apkUrl = "https://github.com/gdemm/TiebaLite/releases/download/$tag/TiebaLite-$version-arm64.apk",
        )
    }

    suspend fun download(
        context: Context,
        release: Release,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "TiebaLite-${release.version}-arm64.apk")
        val request = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "TiebaLite/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "下载失败 HTTP ${response.code}" }
            val body = checkNotNull(response.body) { "下载失败：空响应" }
            val total = body.contentLength()
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) onProgress((downloaded * 100 / total).toInt())
                    }
                }
            }
        }
        check(file.length() > 0) { "下载失败：文件为空" }
        file
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** Android 14/15 未授权「安装未知应用」时跳系统设置页授权，回来再点一次即可安装。 */
    fun requestInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "com.huanchengfly.tieba.post.share.FileProvider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
