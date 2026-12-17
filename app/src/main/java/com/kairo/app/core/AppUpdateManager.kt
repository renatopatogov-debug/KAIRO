package com.kairo.app.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kairo.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
data class GitHubReleaseAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GitHubReleaseAssetDto> = emptyList(),
)

/**
 * Pure semver & asset-selection policy for GitHub Releases (unit-tested on JVM).
 */
object AppUpdateVersionPolicy {

    data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String? = null,
    ) : Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            return when {
                preRelease == null && other.preRelease == null -> 0
                preRelease == null -> 1
                other.preRelease == null -> -1
                else -> preRelease.compareTo(other.preRelease, ignoreCase = true)
            }
        }
    }

    fun normalizeTag(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun parseSemVer(raw: String): SemVer? {
        val cleaned = normalizeTag(raw)
        if (cleaned.isBlank()) return null
        val dashIdx = cleaned.indexOf('-')
        val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val pre = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).takeIf { it.isNotBlank() } else null
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 3) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        return SemVer(
            major = nums[0],
            minor = nums.getOrElse(1) { 0 },
            patch = nums.getOrElse(2) { 0 },
            preRelease = pre,
        )
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remote = parseSemVer(remoteTag) ?: return false
        val normalizedCurrent = normalizeTag(currentVersion).removeSuffix("-debug")
        val current = parseSemVer(normalizedCurrent) ?: return false
        return remote > current
    }

    fun selectApkAsset(assets: List<GitHubReleaseAssetDto>): GitHubReleaseAssetDto? {
        val apks = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
        }
        if (apks.isEmpty()) return null
        return apks.firstOrNull { !it.name.contains("debug", ignoreCase = true) } ?: apks.first()
    }

    /** Prefixo obrigatório das URLs de download (assets publicados pelo release.yml). */
    const val TRUSTED_DOWNLOAD_PREFIX = "https://github.com/renatopatogov-debug/KAIRO/releases/download/"

    fun isTrustedDownloadUrl(url: String): Boolean =
        url.startsWith(TRUSTED_DOWNLOAD_PREFIX) && !url.contains("..")

    /** Localiza o `<apk>.sha256` publicado junto do APK pelo workflow de release. */
    fun selectChecksumAsset(
        assets: List<GitHubReleaseAssetDto>,
        apkName: String,
    ): GitHubReleaseAssetDto? = assets.firstOrNull {
        it.name.equals("$apkName.sha256", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
    }

    private val sha256Regex = Regex("\\b([0-9a-fA-F]{64})\\b")

    /** Extrai o hash do formato `sha256sum` (`<hash>  <arquivo>`); retorna em minúsculas. */
    fun parseSha256(text: String): String? =
        sha256Regex.find(text)?.groupValues?.get(1)?.lowercase()

    fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexLower()

    fun sha256Hex(file: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().toHexLower()
    }

    private fun ByteArray.toHexLower(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /**
     * Regra de assinatura: só bloqueia quando ambos os conjuntos são conhecidos e não se cruzam.
     * Se o Android não conseguir ler a assinatura do arquivo, o instalador do sistema continua
     * rejeitando APKs com assinatura diferente da instalada.
     */
    fun signersCompatible(installed: Set<String>, archive: Set<String>): Boolean =
        installed.isEmpty() || archive.isEmpty() || installed.any { it in archive }
}

enum class AppUpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    NEEDS_INSTALL_PERMISSION,
    ERROR,
}

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val notes: String,
    val downloadUrl: String,
    val assetName: String,
    val assetSizeBytes: Long,
    val htmlUrl: String,
    val checksumUrl: String? = null,
    val expectedSha256: String? = null,
)

data class AppUpdateState(
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val status: AppUpdateStatus = AppUpdateStatus.IDLE,
    val availableUpdate: AppUpdateInfo? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val errorMessage: String? = null,
) {
    val progressPercent: Int
        get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0

    val hasUpdateBanner: Boolean
        get() = status == AppUpdateStatus.AVAILABLE ||
            status == AppUpdateStatus.READY_TO_INSTALL ||
            status == AppUpdateStatus.NEEDS_INSTALL_PERMISSION
}

class AppUpdateManager(
    private val context: Context,
    private val httpClient: KairoHttpClient,
) {
    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/renatopatogov-debug/KAIRO/releases/latest"
        private const val MIN_VALID_APK_BYTES = 100_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    private fun updatesDir(): File = File(context.cacheDir, "updates").apply { mkdirs() }

    private fun safeFileName(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "kairo-update.apk" }

    fun checkForUpdates(silent: Boolean = false) {
        if (_state.value.status == AppUpdateStatus.CHECKING ||
            _state.value.status == AppUpdateStatus.DOWNLOADING
        ) {
            return
        }
        scope.launch {
            if (!silent) {
                _state.update {
                    it.copy(
                        status = AppUpdateStatus.CHECKING,
                        errorMessage = null,
                    )
                }
            }
            try {
                val rawJson = httpClient.getText(
                    url = LATEST_RELEASE_URL,
                    headers = mapOf(
                        "Accept" to "application/vnd.github+json",
                        "User-Agent" to "KAIRO-Android/${BuildConfig.VERSION_NAME}",
                    ),
                    timeoutMs = 10_000L,
                )
                val release = KairoJson.decodeFromString(GitHubReleaseDto.serializer(), rawJson)
                if (release.draft || release.prerelease || release.tagName.isBlank()) {
                    if (!silent) {
                        _state.update {
                            it.copy(
                                status = AppUpdateStatus.UP_TO_DATE,
                                availableUpdate = null,
                                errorMessage = null,
                            )
                        }
                    }
                    return@launch
                }

                if (!AppUpdateVersionPolicy.isNewerVersion(release.tagName, BuildConfig.VERSION_NAME)) {
                    _state.update {
                        it.copy(
                            status = if (silent) AppUpdateStatus.IDLE else AppUpdateStatus.UP_TO_DATE,
                            availableUpdate = null,
                            errorMessage = null,
                        )
                    }
                    return@launch
                }

                val apkAsset = AppUpdateVersionPolicy.selectApkAsset(release.assets)
                if (apkAsset == null) {
                    if (!silent) {
                        _state.update {
                            it.copy(
                                status = AppUpdateStatus.ERROR,
                                errorMessage = "Release ${release.tagName} publicada sem arquivo APK anexado.",
                            )
                        }
                    }
                    return@launch
                }

                val versionName = AppUpdateVersionPolicy.normalizeTag(release.tagName)
                val checksumAsset = AppUpdateVersionPolicy.selectChecksumAsset(release.assets, apkAsset.name)
                val info = AppUpdateInfo(
                    tagName = release.tagName,
                    versionName = versionName,
                    releaseName = release.name.ifBlank { "KAIRO v$versionName" },
                    notes = release.body.trim(),
                    downloadUrl = apkAsset.browserDownloadUrl,
                    assetName = apkAsset.name,
                    assetSizeBytes = apkAsset.size,
                    htmlUrl = release.htmlUrl,
                    checksumUrl = checksumAsset?.browserDownloadUrl,
                    expectedSha256 = checksumAsset?.let { runCatching { fetchExpectedSha256(it.browserDownloadUrl) }.getOrNull() },
                )

                val cachedApk = File(updatesDir(), safeFileName(apkAsset.name))
                val alreadyDownloaded = cachedApk.exists() &&
                    cachedApk.length() >= MIN_VALID_APK_BYTES &&
                    (apkAsset.size <= 0L || cachedApk.length() == apkAsset.size) &&
                    withContext(Dispatchers.IO) { verifyApk(cachedApk, info.expectedSha256) } == null

                _state.update {
                    it.copy(
                        status = if (alreadyDownloaded) AppUpdateStatus.READY_TO_INSTALL else AppUpdateStatus.AVAILABLE,
                        availableUpdate = info,
                        downloadedBytes = if (alreadyDownloaded) cachedApk.length() else 0L,
                        totalBytes = if (alreadyDownloaded) cachedApk.length() else apkAsset.size,
                        downloadedApkPath = if (alreadyDownloaded) cachedApk.absolutePath else null,
                        errorMessage = null,
                    )
                }
            } catch (e: HttpException) {
                if (!silent) {
                    val msg = if (e.code == 404) {
                        "Nenhuma versão publicada encontrada ainda no GitHub Releases."
                    } else {
                        "Falha ao consultar GitHub (HTTP ${e.code})."
                    }
                    _state.update { it.copy(status = AppUpdateStatus.ERROR, errorMessage = msg) }
                }
            } catch (e: Exception) {
                if (!silent) {
                    _state.update {
                        it.copy(
                            status = AppUpdateStatus.ERROR,
                            errorMessage = e.message ?: "Erro ao verificar atualizações.",
                        )
                    }
                }
            }
        }
    }

    fun downloadAndInstall() {
        val info = _state.value.availableUpdate ?: return
        if (downloadJob?.isActive == true) return

        val existingPath = _state.value.downloadedApkPath
        if (existingPath != null) {
            val existing = File(existingPath)
            if (existing.exists() && existing.length() >= MIN_VALID_APK_BYTES) {
                installDownloadedApk()
                return
            }
        }

        downloadJob = scope.launch {
            val dir = updatesDir()
            val targetApk = File(dir, safeFileName(info.assetName))
            val partFile = File(dir, "${safeFileName(info.assetName)}.part")

            _state.update {
                it.copy(
                    status = AppUpdateStatus.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = info.assetSizeBytes,
                    errorMessage = null,
                )
            }

            try {
                if (!AppUpdateVersionPolicy.isTrustedDownloadUrl(info.downloadUrl)) {
                    error("Origem do APK não confiável; atualização bloqueada.")
                }
                val expectedSha = info.expectedSha256
                    ?: info.checksumUrl?.let { fetchExpectedSha256(it) }
                    ?: error("Release sem checksum SHA-256 válido; atualização bloqueada por segurança.")

                withContext(Dispatchers.IO) {
                    dir.listFiles()?.forEach { f ->
                        if (f.name != targetApk.name) f.delete()
                    }
                    val client = httpClient.okHttp.newBuilder()
                        .readTimeout(120_000L, TimeUnit.MILLISECONDS)
                        .followRedirects(true)
                        .followSslRedirects(false)
                        .build()
                    val request = Request.Builder()
                        .url(info.downloadUrl)
                        .header("User-Agent", "KAIRO-Android/${BuildConfig.VERSION_NAME}")
                        .get()
                        .build()

                    client.newCall(request).execute().use { res ->
                        if (!res.isSuccessful) {
                            throw HttpException(res.code, "HTTP ${res.code} ao baixar APK")
                        }
                        val body = res.body ?: error("Resposta vazia ao baixar APK")
                        val total = body.contentLength().takeIf { it > 0L } ?: info.assetSizeBytes
                        var downloaded = 0L
                        var lastUiEmitMs = 0L
                        val buf = ByteArray(16 * 1024)

                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                while (true) {
                                    val read = input.read(buf)
                                    if (read == -1) break
                                    output.write(buf, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiEmitMs >= 140L) {
                                        lastUiEmitMs = now
                                        _state.update {
                                            it.copy(
                                                downloadedBytes = downloaded,
                                                totalBytes = total.coerceAtLeast(downloaded),
                                            )
                                        }
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (partFile.length() < MIN_VALID_APK_BYTES) {
                            partFile.delete()
                            error("Arquivo baixado inválido ou incompleto.")
                        }
                        verifyApk(partFile, expectedSha)?.let { problem ->
                            partFile.delete()
                            error(problem)
                        }
                        if (targetApk.exists()) targetApk.delete()
                        if (!partFile.renameTo(targetApk)) {
                            partFile.copyTo(targetApk, overwrite = true)
                            partFile.delete()
                        }
                    }
                }

                _state.update {
                    it.copy(
                        downloadedBytes = targetApk.length(),
                        totalBytes = targetApk.length(),
                        downloadedApkPath = targetApk.absolutePath,
                        errorMessage = null,
                    )
                }
                triggerInstall(targetApk)
            } catch (e: Exception) {
                partFile.delete()
                _state.update {
                    it.copy(
                        status = AppUpdateStatus.ERROR,
                        errorMessage = e.message ?: "Falha ao baixar a atualização.",
                    )
                }
            }
        }
    }

    fun installDownloadedApk() {
        val file = _state.value.downloadedApkPath?.let(::File)?.takeIf {
            it.exists() && it.length() >= MIN_VALID_APK_BYTES
        }
        if (file == null) {
            _state.update {
                it.copy(
                    status = AppUpdateStatus.AVAILABLE,
                    downloadedApkPath = null,
                )
            }
            return
        }
        val expectedSha = _state.value.availableUpdate?.expectedSha256
        scope.launch {
            // Revalida o arquivo em cache antes de cada instalação (hash + assinatura).
            val problem = withContext(Dispatchers.IO) { verifyApk(file, expectedSha) }
            if (problem != null) {
                file.delete()
                _state.update {
                    it.copy(
                        status = AppUpdateStatus.ERROR,
                        downloadedApkPath = null,
                        errorMessage = problem,
                    )
                }
                return@launch
            }
            triggerInstall(file)
        }
    }

    private suspend fun fetchExpectedSha256(url: String): String? {
        if (!AppUpdateVersionPolicy.isTrustedDownloadUrl(url)) return null
        val text = httpClient.getText(
            url = url,
            headers = mapOf("User-Agent" to "KAIRO-Android/${BuildConfig.VERSION_NAME}"),
            timeoutMs = 10_000L,
        )
        return AppUpdateVersionPolicy.parseSha256(text)
    }

    /** Retorna `null` se o APK é íntegro e compatível; caso contrário, a mensagem de erro. */
    private fun verifyApk(apk: File, expectedSha256: String?): String? {
        if (expectedSha256.isNullOrBlank()) {
            return "Release sem checksum SHA-256 válido; atualização bloqueada por segurança."
        }
        val actual = runCatching { AppUpdateVersionPolicy.sha256Hex(apk) }.getOrNull()
            ?: return "Não foi possível ler o APK baixado."
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            return "Checksum SHA-256 não confere; o APK foi descartado."
        }
        val pm = context.packageManager
        val archive = readArchiveInfo(apk)
            ?: return "APK baixado inválido (não foi possível ler o pacote)."
        val basePackage = context.packageName.removeSuffix(".debug")
        if (archive.packageName != basePackage) {
            return "APK baixado pertence a outro aplicativo (${archive.packageName})."
        }
        // Em builds debug o pacote instalado é outro (.debug), então só comparamos assinatura
        // quando o APK vai substituir este mesmo aplicativo.
        if (archive.packageName == context.packageName) {
            val installed = runCatching { signerDigests(installedPackageInfo(pm)) }.getOrDefault(emptySet())
            val incoming = signerDigests(archive)
            if (!AppUpdateVersionPolicy.signersCompatible(installed, incoming)) {
                return "Assinatura do APK difere da versão instalada; atualização bloqueada."
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun readArchiveInfo(apk: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
    }

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(pm: PackageManager): PackageInfo {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return pm.getPackageInfo(context.packageName, flags)
    }

    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo
            when {
                signing == null -> null
                signing.hasMultipleSigners() -> signing.apkContentsSigners
                else -> signing.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        return sigs.orEmpty()
            .map { AppUpdateVersionPolicy.sha256Hex(it.toByteArray()) }
            .toSet()
    }

    private fun triggerInstall(apkFile: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(status = AppUpdateStatus.NEEDS_INSTALL_PERMISSION) }
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return
        }

        _state.update { it.copy(status = AppUpdateStatus.READY_TO_INSTALL) }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }
}
