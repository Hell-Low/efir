package com.example.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class GitHubReleaseInfo(
    val tagName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val releaseHtmlUrl: String,
    val buildNumber: Int?,
    val updatedAtMs: Long,
    val assetId: Long,
    val apkAssetName: String = ""
) {
    val displayVersion: String
        get() {
            val semVer = GitHubUpdateChecker.extractSemVer(releaseTitle)
                ?: GitHubUpdateChecker.extractSemVer(releaseNotes)
                ?: GitHubUpdateChecker.extractSemVer(tagName)
            return when {
                semVer != null && buildNumber != null -> "v$semVer (Сборка #$buildNumber)"
                semVer != null -> "v$semVer"
                buildNumber != null -> "v1.3.$buildNumber (Сборка #$buildNumber)"
                tagName.isNotBlank() && tagName != "latest-apk" -> tagName
                releaseTitle.isNotBlank() -> releaseTitle
                else -> "Новая сборка"
            }
        }
}

data class GitHubUpdateState(
    val repoSlug: String = "",
    val currentBuildNumber: Int = 0,
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val isChecking: Boolean = false,
    val availableUpdate: GitHubReleaseInfo? = null,
    val upToDateChecked: Boolean = false,
    val errorMessage: String? = null,
    val isDismissed: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val downloadedApkPath: String? = null,
    val downloadError: String? = null
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: GitHubReleaseInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

sealed interface ApkDownloadResult {
    data class Success(val apkFile: File) : ApkDownloadResult
    data class Failed(val reason: String) : ApkDownloadResult
}

object GitHubUpdateChecker {

    private const val PREFS_NAME = "ether_update_prefs"
    private const val KEY_DISMISSED_ASSET_ID = "dismissed_asset_id"
    private val BUILD_NUMBER_REGEX = Regex("""(?:Сборка|Build)\s*#(\d+)""", RegexOption.IGNORE_CASE)
    private val REPO_SLUG_REGEX = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")

    fun getConfiguredRepo(): String {
        return normalizeRepoSlug(BuildConfig.GITHUB_REPO).orEmpty()
    }

    fun dismissRelease(context: Context, assetId: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_DISMISSED_ASSET_ID, assetId)
            .apply()
    }

    fun isReleaseDismissed(context: Context, assetId: Long): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_DISMISSED_ASSET_ID, -1L) == assetId
    }

    fun normalizeRepoSlug(input: String): String? {
        var cleaned = input.trim()
        if (cleaned.isEmpty()) return null
        cleaned = cleaned
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trimStart('/')
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        val candidate = "$owner/$repo"
        return if (REPO_SLUG_REGEX.matches(candidate)) candidate else null
    }

    suspend fun checkForUpdates(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val slug = getConfiguredRepo().ifBlank {
            return@withContext UpdateCheckResult.Failed("Автопроверка работает только в сборках из GitHub")
        }

        val apiUrl = "https://api.github.com/repos/$slug/releases?per_page=8"
        val responseBody = runCatching {
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "EtherP2P-Android-Updater")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = when (code) {
                        404 -> "Релизы пока не опубликованы"
                        403 -> "Лимит запросов GitHub API, попробуйте позже"
                        else -> "Ошибка проверки обновлений: HTTP $code"
                    }
                    return@withContext UpdateCheckResult.Failed(err)
                }
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { error ->
            return@withContext UpdateCheckResult.Failed(
                error.localizedMessage ?: "Нет подключения к GitHub"
            )
        }

        val remote = parseReleasesJson(responseBody)
            ?: return@withContext UpdateCheckResult.Failed("В релизах пока нет APK-файла")

        val installedTimeMs = getInstalledUpdateTimeMs(context)
        val isNewer = isRemoteUpdateNewer(
            remote = remote,
            currentBuildNumber = BuildConfig.GITHUB_BUILD_NUMBER,
            currentBuildTimeMs = BuildConfig.GITHUB_BUILD_TIME_MS,
            installedTimeMs = installedTimeMs,
            currentVersionName = BuildConfig.VERSION_NAME
        )

        if (isNewer) {
            UpdateCheckResult.UpdateAvailable(remote)
        } else {
            UpdateCheckResult.UpToDate
        }
    }

    fun getUpdatesCacheDir(context: Context): File {
        return File(context.cacheDir, "apk_updates")
    }

    fun cleanupDownloadedApks(context: Context): Int {
        val dir = getUpdatesCacheDir(context)
        if (!dir.exists()) return 0
        var deleted = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }

    internal fun sanitizeApkFileName(rawName: String): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val withExt = if (safe.endsWith(".apk", ignoreCase = true)) safe else "$safe.apk"
        return withExt.takeIf { it.length > 4 } ?: "ether-update.apk"
    }

    internal fun formatBytesShort(bytes: Long): String {
        if (bytes < 0L) return "—"
        return when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f МБ", bytes / (1024f * 1024f))
            bytes >= 1024L -> "${bytes / 1024L} КБ"
            else -> "$bytes Б"
        }
    }

    internal fun formatApkBytesLabel(downloaded: Long, total: Long): String {
        return if (total > 0L) {
            "${formatBytesShort(downloaded)} / ${formatBytesShort(total)}"
        } else {
            formatBytesShort(downloaded)
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        assetName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        val dir = getUpdatesCacheDir(context)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        cleanupDownloadedApks(context)

        val safeName = sanitizeApkFileName(assetName)
        val targetFile = File(dir, safeName)
        val partFile = File(dir, "$safeName.part")
        if (partFile.exists()) partFile.delete()
        if (targetFile.exists()) targetFile.delete()

        var conn: HttpURLConnection? = null
        try {
            var currentUrl = downloadUrl
            var redirects = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "EtherP2P-Android-Updater")
                }
                val code = connection.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val nextLocation = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (nextLocation.isNullOrBlank() || redirects >= 5) {
                        return@withContext ApkDownloadResult.Failed("Некорректный редирект при скачивании (HTTP $code)")
                    }
                    currentUrl = URL(URL(currentUrl), nextLocation).toString()
                    redirects++
                    continue
                }
                conn = connection
                if (code !in 200..299) {
                    return@withContext ApkDownloadResult.Failed("Ошибка загрузки APK: HTTP $code")
                }
                break
            }

            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            onProgress(0L, totalBytes)

            BufferedInputStream(conn.inputStream, 16 * 1024).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var lastEmitBytes = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastEmitBytes >= 48 * 1024L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastEmitBytes = downloaded
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext ApkDownloadResult.Failed("Скачан пустой APK-файл")
            }
            if (totalBytes > 0L && downloaded < totalBytes) {
                partFile.delete()
                return@withContext ApkDownloadResult.Failed("Загрузка оборвалась раньше времени")
            }

            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            onProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
            ApkDownloadResult.Success(targetFile)
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            ApkDownloadResult.Failed(t.localizedMessage ?: "Не удалось скачать APK")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun parseReleasesJson(jsonArrayText: String): GitHubReleaseInfo? {
        val array = runCatching { JSONArray(jsonArrayText) }.getOrNull() ?: return null
        val candidates = mutableListOf<GitHubReleaseInfo>()

        for (i in 0 until array.length()) {
            val releaseObj = array.optJSONObject(i) ?: continue
            if (releaseObj.optBoolean("draft", false)) continue

            val assets = releaseObj.optJSONArray("assets") ?: continue
            val apkCandidates = mutableListOf<ApkAssetCandidate>()

            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val assetName = asset.optString("name")
                if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                val candidateUrl = asset.optString("browser_download_url")
                if (candidateUrl.isBlank()) continue
                apkCandidates += ApkAssetCandidate(
                    name = assetName,
                    downloadUrl = candidateUrl,
                    updatedAtMs = parseIso8601Millis(asset.optString("updated_at")),
                    assetId = asset.optLong("id", 0L)
                )
            }
            val bestAsset = selectNewestApkAsset(apkCandidates) ?: continue

            val tagName = releaseObj.optString("tag_name")
            val title = releaseObj.optString("name")
            val body = releaseObj.optString("body")
            val htmlUrl = releaseObj.optString("html_url")
            val publishedMs = parseIso8601Millis(releaseObj.optString("published_at"))
            val updatedAtMs = if (bestAsset.updatedAtMs > 0L) bestAsset.updatedAtMs else publishedMs
            val buildNumber = extractBuildNumber(title) ?: extractBuildNumber(body)

            candidates += GitHubReleaseInfo(
                tagName = tagName,
                releaseTitle = title,
                releaseNotes = body,
                apkDownloadUrl = bestAsset.downloadUrl,
                releaseHtmlUrl = htmlUrl,
                buildNumber = buildNumber,
                updatedAtMs = updatedAtMs,
                assetId = bestAsset.assetId.coerceAtLeast(0L),
                apkAssetName = bestAsset.name
            )
        }

        return candidates.maxWithOrNull(
            compareBy<GitHubReleaseInfo> { it.buildNumber ?: -1 }
                .thenBy { it.updatedAtMs }
        )
    }

    internal data class ApkAssetCandidate(
        val name: String,
        val downloadUrl: String,
        val updatedAtMs: Long,
        val assetId: Long
    )

    internal fun selectNewestApkAsset(assets: List<ApkAssetCandidate>): ApkAssetCandidate? {
        return assets
            .filter { it.name.endsWith(".apk", ignoreCase = true) && it.downloadUrl.isNotBlank() }
            .maxWithOrNull(
                compareBy<ApkAssetCandidate> { it.updatedAtMs }
                    .thenBy { it.assetId }
            )
    }

    private val SEMVER_REGEX = Regex("""\bv?(\d+\.\d+\.\d+)\b""", RegexOption.IGNORE_CASE)

    fun isRemoteUpdateNewer(
        remote: GitHubReleaseInfo,
        currentBuildNumber: Int,
        currentBuildTimeMs: Long,
        installedTimeMs: Long,
        currentVersionName: String
    ): Boolean {
        if (remote.buildNumber != null && currentBuildNumber > 0) {
            return remote.buildNumber > currentBuildNumber
        }
        val remoteSemVer = extractSemVer(remote.releaseTitle)
            ?: extractSemVer(remote.releaseNotes)
            ?: remote.tagName
        if (isSemVerNewer(remoteSemVer, currentVersionName)) {
            return true
        }
        val referenceMs = maxOf(currentBuildTimeMs, installedTimeMs)
        if (referenceMs > 0L && remote.updatedAtMs > 0L) {
            return remote.updatedAtMs > referenceMs + 300_000L
        }
        return false
    }

    internal fun extractSemVer(text: String): String? {
        return SEMVER_REGEX.find(text)?.groupValues?.getOrNull(1)
    }

    internal fun extractBuildNumber(text: String): Int? {
        return BUILD_NUMBER_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun isSemVerNewer(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag) ?: return false
        val localParts = parseVersionParts(currentVersion) ?: return false
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int>? {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isEmpty() || !cleaned[0].isDigit()) return null
        val numericPrefix = cleaned.takeWhile { it.isDigit() || it == '.' }
        val parts = numericPrefix.split('.').mapNotNull { it.toIntOrNull() }
        return parts.takeIf { it.isNotEmpty() }
    }

    internal fun parseIso8601Millis(raw: String): Long {
        if (raw.isBlank()) return 0L
        val normalized = raw.trim().replace(Regex("\\.\\d+Z$"), "Z")
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(normalized)?.time ?: 0L
        }.getOrDefault(0L)
    }

    private fun getInstalledUpdateTimeMs(context: Context): Long {
        return runCatching {
            val info = getPackageInfoCompat(context, 0)
            info.lastUpdateTime
        }.getOrDefault(0L)
    }

    fun getInstalledVersionCode(context: Context): Long {
        return runCatching {
            PackageInfoCompat.getLongVersionCode(getPackageInfoCompat(context, 0))
        }.getOrDefault(BuildConfig.VERSION_CODE.toLong())
    }

    fun getInstalledSigningCertShortHex(context: Context): String {
        return runCatching {
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = getPackageInfoCompat(context, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return@runCatching ""
                val signers = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                signers?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = getPackageInfoCompat(context, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return@runCatching ""

            val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
            digest.take(4).joinToString("") { "%02X".format(it) }
        }.getOrDefault("")
    }

    private fun getPackageInfoCompat(context: Context, flags: Int) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(flags.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, flags)
        }
}
