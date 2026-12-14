package com.neonsong.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class UpdateInfo(
    val isChecking: Boolean = false,
    val isUpdateAvailable: Boolean = false,
    val latestVersion: String = "",
    val currentVersion: String = "",
    val releaseNotes: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String? = null,
    val isDismissed: Boolean = false,
    val message: String? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val isDownloaded: Boolean = false,
)

@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
) {
    companion object {
        const val PREFS_NAME = "neon_song_updates"
        const val KEY_CUSTOM_UPDATE_URL = "custom_update_manifest_url"
        const val KEY_DISMISSED_VERSION = "dismissed_version"

        // Default GitHub releases endpoint and raw manifest fallback
        const val DEFAULT_GITHUB_API_URL = "https://api.github.com/repos/ansh2222949/Neon-song/releases/latest"
        private const val STARTUP_CHECK_DELAY_MS = 15_000L
        private const val LAST_SUCCESS = "last_successful_check"
        private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
        const val DEFAULT_MANIFEST_URL = "https://raw.githubusercontent.com/ansh2222949/Neon-song/main/version.json"

        internal data class ApkValidationResult(
            val canInstall: Boolean,
            val signatureMismatch: Boolean = false,
            val message: String? = null,
        )

        private fun isSecureUrl(raw: String): Boolean {
            val url = raw.toHttpUrlOrNull() ?: return false
            return url.isHttps && url.username.isEmpty() && url.password.isEmpty()
        }

        internal fun buildUpdateSourceUrls(customUrl: String?): List<String> {
            val trimmed = customUrl?.trim()?.takeIf(::isSecureUrl)
            return listOfNotNull(
                trimmed,
                DEFAULT_GITHUB_API_URL,
                DEFAULT_MANIFEST_URL,
            ).distinct()
        }

        internal fun selectPreferredApkAsset(assets: List<Pair<String, String>>): String? {
            if (assets.isEmpty()) return null
            val apkAssets = assets.filter { (name, url) ->
                name.endsWith(".apk", ignoreCase = true) && isSecureUrl(url)
            }
            if (apkAssets.isEmpty()) return null

            return apkAssets.firstOrNull { (name, _) ->
                name.equals("NeonSong.apk", ignoreCase = true)
            }?.second
                ?: apkAssets.firstOrNull { (name, _) ->
                    val lower = name.lowercase()
                    !lower.contains("android7") &&
                        !lower.contains("raw") &&
                        !lower.contains("uncompressed") &&
                        !lower.contains("debug")
                }?.second
                ?: apkAssets.firstOrNull { (name, _) ->
                    val lower = name.lowercase()
                    !lower.contains("android7") && !lower.contains("debug")
                }?.second
                ?: apkAssets.firstOrNull()?.second
        }

        internal fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        internal fun evaluateApkInstallability(
            expectedPackageName: String,
            installedVersionCode: Long?,
            installedSigningDigests: Set<String>,
            archivePackageName: String?,
            archiveVersionCode: Long,
            archiveVersionName: String?,
            archiveSigningDigests: Set<String>,
        ): ApkValidationResult {
            if (archivePackageName != expectedPackageName) {
                return ApkValidationResult(
                    canInstall = false,
                    message = "Downloaded APK package ($archivePackageName) does not match $expectedPackageName.",
                )
            }
            if (installedVersionCode == null || installedVersionCode <= 0L || archiveVersionCode <= installedVersionCode) {
                val versionLabel = archiveVersionName?.takeIf { it.isNotBlank() } ?: archiveVersionCode.toString()
                return ApkValidationResult(
                    canInstall = false,
                    message = "Downloaded APK (v$versionLabel, code $archiveVersionCode) is not newer than installed build (code $installedVersionCode).",
                )
            }
            if (installedSigningDigests.isEmpty() || archiveSigningDigests != installedSigningDigests) {
                return ApkValidationResult(
                    canInstall = false,
                    signatureMismatch = true,
                    message = "Update blocked because the signing certificate could not be verified.",
                )
            }
            return ApkValidationResult(canInstall = true)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _updateInfo = MutableStateFlow(
        UpdateInfo(
            currentVersion = getCurrentVersion(),
        )
    )
    val updateInfo: StateFlow<UpdateInfo> = _updateInfo.asStateFlow()

    init {
        scope.launch {
            delay(STARTUP_CHECK_DELAY_MS)
            val age = System.currentTimeMillis() - prefs.getLong(LAST_SUCCESS, 0L)
            if (age !in 0L until CHECK_INTERVAL_MS) checkForUpdate(isSilent = true)
        }
    }

    fun getCurrentVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: com.neonsong.app.BuildConfig.VERSION_NAME
    } catch (_: Exception) {
        com.neonsong.app.BuildConfig.VERSION_NAME
    }

    fun getCustomUpdateUrl(): String {
        return prefs.getString(KEY_CUSTOM_UPDATE_URL, "") ?: ""
    }

    fun setCustomUpdateUrl(url: String) {
        if (url.isNotBlank() && !isSecureUrl(url.trim())) {
            _updateInfo.update { it.copy(message = "Enter an HTTPS update URL without a username or password.") }
            return
        }
        prefs.edit().putString(KEY_CUSTOM_UPDATE_URL, url.trim()).apply()
        checkForUpdate(isSilent = false)
    }

    @Synchronized
    fun checkForUpdate(isSilent: Boolean = false) {
        if (_updateInfo.value.isChecking) return
        _updateInfo.update { it.copy(isChecking = true) }
        scope.launch {
            _updateInfo.update {
                it.copy(
                    isChecking = true,
                    message = if (!isSilent) "Checking for updates..." else it.message,
                )
            }

            val currentVer = getCurrentVersion()
            val urlsToTry = buildUpdateSourceUrls(getCustomUpdateUrl())

            var foundUpdate = false
            for (targetUrl in urlsToTry) {
                try {
                    val request = Request.Builder()
                        .url(targetUrl)
                        .header("Accept", "application/json")
                        .header("User-Agent", "NeonSong-App/${currentVer}")
                        .build()

                    val response = okHttpClient.newCall(request).execute()
                    if (!response.isSuccessful) {
                        response.close()
                        continue
                    }

                    val body = response.body?.string().orEmpty()
                    response.close()
                    if (body.isBlank()) continue

                    val json = JSONObject(body)
                    var remoteVersion = ""
                    var releaseNotes = ""
                    var releaseUrl = ""
                    var downloadUrl: String? = null

                    if (json.has("tag_name")) {
                        // GitHub Release JSON structure
                        if (json.optBoolean("draft", false)) continue
                        remoteVersion = json.optString("tag_name", "").removePrefix("v").removePrefix("V")
                        releaseNotes = json.optString("body", "")
                        releaseUrl = json.optString("html_url", "")

                        val assets = json.optJSONArray("assets") ?: JSONArray()
                        val apkAssets = buildList {
                            for (i in 0 until assets.length()) {
                                val asset = assets.optJSONObject(i) ?: continue
                                val assetName = asset.optString("name", "")
                                val url = asset.optString("browser_download_url", "")
                                if (assetName.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                                    add(assetName to url)
                                }
                            }
                        }
                        downloadUrl = selectPreferredApkAsset(apkAssets)
                        if (downloadUrl.isNullOrBlank()) continue
                    } else if (json.has("version")) {
                        // Custom version.json manifest structure
                        remoteVersion = json.optString("version", "").removePrefix("v").removePrefix("V")
                        releaseNotes = json.optString("changelog", json.optString("releaseNotes", ""))
                        releaseUrl = json.optString("releaseUrl", "")
                        downloadUrl = json.optString("downloadUrl").takeIf { it.isNotBlank() }
                    }

                    if (downloadUrl != null && !isSecureUrl(downloadUrl)) continue
                    if (!isSecureUrl(releaseUrl)) releaseUrl = ""
                    if (remoteVersion.isNotBlank()) {
                        val isNewer = isNewerVersion(remoteVersion, currentVer)
                        val dismissed = prefs.getString(KEY_DISMISSED_VERSION, "") ?: ""
                        val isDismissed = (dismissed == remoteVersion)

                        _updateInfo.update {
                            it.copy(
                                isChecking = false,
                                isUpdateAvailable = isNewer,
                                latestVersion = remoteVersion,
                                releaseNotes = releaseNotes,
                                releaseUrl = releaseUrl,
                                downloadUrl = downloadUrl,
                                isDismissed = isDismissed,
                                message = if (isNewer) "Version $remoteVersion is available!" else if (!isSilent) "Neon Song is up to date (v$currentVer)" else null,
                            )
                        }
                        if (!isNewer || isDismissed) {
                            prefs.edit().putLong(LAST_SUCCESS, System.currentTimeMillis()).apply()
                        }
                        foundUpdate = true
                        break
                    }
                } catch (_: Exception) {
                    // Try next fallback endpoint
                }
            }

            if (!foundUpdate) {
                _updateInfo.update {
                    it.copy(
                        isChecking = false,
                        isUpdateAvailable = false,
                        message = if (!isSilent) "Could not check for updates. Try again later." else null,
                    )
                }
            }
        }
    }

    fun dismissUpdate(version: String) {
        val clean = version.removePrefix("v").removePrefix("V")
        prefs.edit().putString(KEY_DISMISSED_VERSION, clean).apply()
        _updateInfo.update { it.copy(isDismissed = true) }
    }

    fun openUpdate(context: Context) {
        val targetUrl = _updateInfo.value.releaseUrl
        if (!isSecureUrl(targetUrl)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) { }
    }

    @Synchronized
    fun downloadAndInstall(activityContext: Context) {
        if (_updateInfo.value.isDownloading) return
        val downloadUrl = _updateInfo.value.downloadUrl
        if (downloadUrl.isNullOrBlank()) {
            openUpdate(activityContext)
            return
        }

        _updateInfo.update { it.copy(isDownloading = true, isDownloaded = false, downloadProgress = 0.05f) }
        scope.launch {
            var partial: File? = null
            try {
                val updatesDir = File(context.cacheDir, "updates")
                if (!updatesDir.exists()) updatesDir.mkdirs()
                updatesDir.listFiles()?.filter { it.name.startsWith("NeonSong-update") &&
                    it.extension == "apk" && System.currentTimeMillis() - it.lastModified() > 86_400_000L
                }?.forEach { it.delete() }
                val apkFile = File.createTempFile("NeonSong-update-", ".apk", updatesDir).also { partial = it }
                require(isSecureUrl(downloadUrl)) { "An HTTPS update URL is required" }
                val request = Request.Builder().url(downloadUrl).build()
                okHttpClient.newCall(request).execute().use { response ->
                    check(response.isSuccessful && response.request.url.isHttps)
                    val body = checkNotNull(response.body)
                    val totalBytes = body.contentLength()
                    FileOutputStream(apkFile).use { output ->
                        val input = body.byteStream()
                        val buffer = ByteArray(8192)
                        var received = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            received += read
                            check(received <= 512L * 1024 * 1024)
                            output.write(buffer, 0, read)
                            if (totalBytes > 0) {
                                val progress = (received.toFloat() / totalBytes).coerceIn(0.05f, 0.99f)
                                _updateInfo.update { it.copy(downloadProgress = progress) }
                            }
                        }
                    }
                }

                val archiveInfo = readArchivePackageInfo(apkFile)
                if (archiveInfo == null || apkFile.length() == 0L) {
                    apkFile.delete()
                    _updateInfo.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = 0f,
                            isDownloaded = false,
                            message = "Update blocked because the downloaded APK is invalid.",
                        )
                    }
                    return@launch
                }

                val installedInfo = readInstalledPackageInfo()
                val validation = evaluateApkInstallability(
                    expectedPackageName = context.packageName,
                    installedVersionCode = installedInfo?.let(PackageInfoCompat::getLongVersionCode),
                    installedSigningDigests = extractSigningDigests(installedInfo),
                    archivePackageName = archiveInfo.packageName,
                    archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo),
                    archiveVersionName = archiveInfo.versionName,
                    archiveSigningDigests = extractSigningDigests(archiveInfo),
                )

                if (!validation.canInstall) {
                    apkFile.delete()
                    _updateInfo.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = 0f,
                            isDownloaded = false,
                            isUpdateAvailable = false,
                            message = validation.message ?: "Downloaded build is not newer than the installed app.",
                        )
                    }
                    return@launch
                }

                _updateInfo.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 1.0f,
                        isDownloaded = true,
                        message = validation.message ?: it.message,
                    )
                }

                withContext(Dispatchers.Main) {
                    installApk(activityContext, apkFile)
                }
            } catch (_: Exception) {
                partial?.delete()
                _updateInfo.update { it.copy(isDownloading = false, isDownloaded = false, downloadProgress = 0f,
                    message = "Could not download or verify this update.") }
            }
        }
    }

    private fun readInstalledPackageInfo(): PackageInfo? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(
            context.packageName,
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES,
        )
    } catch (_: Exception) {
        null
    }

    private fun readArchivePackageInfo(apkFile: File): PackageInfo? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES,
        )
    } catch (_: Exception) {
        null
    }

    private fun extractSigningDigests(packageInfo: PackageInfo?): Set<String> {
        @Suppress("DEPRECATION")
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.signingInfo?.apkContentsSigners
        } else {
            packageInfo?.signatures
        }
        return signatures.orEmpty().mapTo(linkedSetOf()) { sig ->
            sha256Hex(sig.toByteArray())
        }
    }

    private fun installApk(activityContext: Context, apkFile: File) {
        try {
            val authority = "${context.packageName}.provider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activityContext.startActivity(installIntent)
        } catch (_: Exception) {
            _updateInfo.update { it.copy(message = "Could not open the Android package installer.") }
        }
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        if (remote.isBlank() || local.isBlank()) return false
        val cleanRemote = remote.removePrefix("v").removePrefix("V").substringBefore("-")
        val cleanLocal = local.removePrefix("v").removePrefix("V").substringBefore("-")
        if (cleanRemote == cleanLocal) return false

        val rParts = cleanRemote.split(".").mapNotNull { it.toIntOrNull() }
        val cParts = cleanLocal.split(".").mapNotNull { it.toIntOrNull() }

        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}
