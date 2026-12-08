package com.finals.lr.update

import com.finals.lr.automation.template.TemplateRepository
import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.platform.root.InstallApkUpdate
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

data class RemoteFileArtifact(
    val path: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class RemoteTemplateArtifact(
    val id: String,
    val displayProfile: String,
    val path: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class RemoteApkArtifact(
    val versionCode: Long,
    val versionName: String,
    val path: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class UpdateManifest(
    val packVersion: Int,
    val releaseNotes: String,
    val botConfig: RemoteFileArtifact?,
    val templates: List<RemoteTemplateArtifact>,
    val apk: RemoteApkArtifact?,
)

data class UpdateCheckResult(
    val manifest: UpdateManifest,
    val currentPackVersion: Int,
    val currentApkVersionCode: Long,
    val packUpdateAvailable: Boolean,
    val apkUpdateAvailable: Boolean,
)

data class PackSyncResult(
    val packVersion: Int,
    val updatedConfig: Boolean,
    val updatedTemplatesCount: Int,
)

data class ApkInstallResult(
    val versionCode: Long,
    val versionName: String,
    val succeeded: Boolean,
    val errorMessage: String? = null,
)

interface UpdateHttpClient {
    suspend fun getBytes(url: String, bearerToken: String?, maxBytes: Long): ByteArray
    suspend fun downloadToFile(url: String, bearerToken: String?, destination: File, maxBytes: Long): Long
}

class UrlConnectionUpdateHttpClient : UpdateHttpClient {
    override suspend fun getBytes(url: String, bearerToken: String?, maxBytes: Long): ByteArray =
        withContext(Dispatchers.IO) {
            openCheckedConnection(url, bearerToken).useConnection { conn ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                conn.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        total += read
                        require(total <= maxBytes) { "Respons server melebihi batas ukuran" }
                        out.write(buf, 0, read)
                    }
                }
                out.toByteArray()
            }
        }

    override suspend fun downloadToFile(
        url: String,
        bearerToken: String?,
        destination: File,
        maxBytes: Long,
    ): Long = withContext(Dispatchers.IO) {
        openCheckedConnection(url, bearerToken).useConnection { conn ->
            val buf = ByteArray(32 * 1024)
            var total = 0L
            conn.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        total += read
                        require(total <= maxBytes) { "Berkas APK melebihi batas ukuran aman" }
                        output.write(buf, 0, read)
                    }
                    output.fd.sync()
                }
            }
            total
        }
    }

    private fun openCheckedConnection(url: String, bearerToken: String?): HttpURLConnection {
        var currentUrl = url
        val initialScheme = URI(currentUrl).scheme?.lowercase()
        repeat(MAX_REDIRECTS + 1) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "GET"
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
                }
            }
            val code = connection.responseCode
            if (code in 301..308) {
                val location = connection.getHeaderField("Location").orEmpty()
                connection.disconnect()
                require(location.isNotEmpty()) { "Redirect URL kosong" }
                val targetUrl = URL(URL(currentUrl), location).toString()
                val targetScheme = URI(targetUrl).scheme?.lowercase()
                require(!(initialScheme == "https" && targetScheme != "https")) {
                    "Redirect downgrade dari HTTPS tidak diizinkan"
                }
                currentUrl = targetUrl
                return@repeat
            }
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                connection.disconnect()
                throw IllegalStateException("Token server ditolak (HTTP $code)")
            }
            if (code !in 200..299) {
                connection.disconnect()
                throw IllegalStateException("Server update mengembalikan HTTP $code")
            }
            return connection
        }
        throw IllegalStateException("Terlalu banyak redirect dari server update")
    }

    private inline fun <T> HttpURLConnection.useConnection(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 3
    }
}

class HybridOtaUpdater(
    private val httpClient: UpdateHttpClient,
    private val templateRepository: TemplateRepository,
    private val remoteConfigStore: RemoteBotConfigStore,
    private val settingsStore: UpdateSettingsStore,
    private val rootShell: RootShell,
    private val otaApkDirectory: File,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val installCommandFactory: (File) -> RootCommand = { InstallApkUpdate(it.canonicalPath) },
) {
    suspend fun checkForUpdates(currentApkVersionCode: Long): UpdateCheckResult {
        val settings = settingsStore.load()
        val baseUrl = UpdateUrlValidator.normalizeAndValidate(settings.serverUrl)
        val token = settings.bearerToken.ifBlank { null }
        val bytes = httpClient.getBytes("$baseUrl/manifest.json", token, MAX_MANIFEST_BYTES)
        val manifest = parseManifest(String(bytes, StandardCharsets.UTF_8))
        return UpdateCheckResult(
            manifest = manifest,
            currentPackVersion = settings.installedPackVersion,
            currentApkVersionCode = currentApkVersionCode,
            packUpdateAvailable = manifest.packVersion > settings.installedPackVersion,
            apkUpdateAvailable = manifest.apk != null && manifest.apk.versionCode > currentApkVersionCode,
        )
    }

    suspend fun syncBotPack(manifest: UpdateManifest): PackSyncResult {
        val settings = settingsStore.load()
        val baseUrl = UpdateUrlValidator.normalizeAndValidate(settings.serverUrl)
        val token = settings.bearerToken.ifBlank { null }

        // Stage and verify EVERYTHING (config + all templates) before committing a single byte locally.
        val stagedConfigBytes = manifest.botConfig?.let { artifact ->
            require(artifact.sizeBytes in 2L..MAX_CONFIG_BYTES) { "Ukuran bot-config tidak valid" }
            val bytes = httpClient.getBytes("$baseUrl${artifact.path}", token, MAX_CONFIG_BYTES)
            require(Sha256Hasher.hash(bytes).equals(artifact.sha256, ignoreCase = true)) {
                "Checksum SHA-256 bot-config tidak cocok"
            }
            remoteConfigStore.parseJson(String(bytes, StandardCharsets.UTF_8))
            bytes
        }

        val stagedTemplates = manifest.templates.map { template ->
            require(template.sizeBytes in 1L..MAX_TEMPLATE_BYTES) {
                "Ukuran template ${template.id} tidak valid"
            }
            val bytes = httpClient.getBytes("$baseUrl${template.path}", token, MAX_TEMPLATE_BYTES)
            require(Sha256Hasher.hash(bytes).equals(template.sha256, ignoreCase = true)) {
                "Checksum SHA-256 template ${template.id} tidak cocok"
            }
            template to bytes
        }

        if (stagedConfigBytes != null) {
            remoteConfigStore.saveValidated(stagedConfigBytes)
        }
        stagedTemplates.forEach { (template, bytes) ->
            templateRepository.store(template.id, template.displayProfile, bytes)
        }

        settingsStore.save(
            settings.copy(
                serverUrl = baseUrl,
                installedPackVersion = manifest.packVersion,
                lastSyncedAtEpochMillis = clockMillis(),
            ),
        )
        return PackSyncResult(
            packVersion = manifest.packVersion,
            updatedConfig = stagedConfigBytes != null,
            updatedTemplatesCount = stagedTemplates.size,
        )
    }

    suspend fun downloadAndInstallApk(apk: RemoteApkArtifact): ApkInstallResult {
        val settings = settingsStore.load()
        val baseUrl = UpdateUrlValidator.normalizeAndValidate(settings.serverUrl)
        val token = settings.bearerToken.ifBlank { null }
        require(apk.sizeBytes in 1L..MAX_APK_BYTES) { "Ukuran APK server tidak valid" }
        require(otaApkDirectory.isDirectory || otaApkDirectory.mkdirs()) {
            "Gagal membuat direktori unduhan APK"
        }

        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val apkFile = File(otaApkDirectory, "finalslr-v${apk.versionCode}-$suffix.apk")
        try {
            val downloadedBytes = httpClient.downloadToFile("$baseUrl${apk.path}", token, apkFile, MAX_APK_BYTES)
            if (downloadedBytes != apk.sizeBytes) {
                return ApkInstallResult(
                    versionCode = apk.versionCode,
                    versionName = apk.versionName,
                    succeeded = false,
                    errorMessage = "Ukuran APK tidak cocok ($downloadedBytes != ${apk.sizeBytes})",
                )
            }
            val actualHash = sha256File(apkFile)
            if (!actualHash.equals(apk.sha256, ignoreCase = true)) {
                return ApkInstallResult(
                    versionCode = apk.versionCode,
                    versionName = apk.versionName,
                    succeeded = false,
                    errorMessage = "Checksum SHA-256 APK tidak cocok — instalasi dibatalkan",
                )
            }

            val installResult = rootShell.execute(installCommandFactory(apkFile))
            val ok = installResult.succeeded &&
                (installResult.output.isBlank() || installResult.output.contains("Success", ignoreCase = true))
            return if (ok) {
                ApkInstallResult(apk.versionCode, apk.versionName, succeeded = true)
            } else {
                val reason = installResult.errorCode
                    ?: installResult.output.trim().ifEmpty { "EXIT_${installResult.exitCode}" }
                ApkInstallResult(apk.versionCode, apk.versionName, succeeded = false, errorMessage = reason)
            }
        } finally {
            apkFile.delete()
        }
    }

    fun parseManifest(rawJson: String): UpdateManifest {
        val obj = MinimalJson.asObject(MinimalJson.parse(rawJson))
            ?: throw IllegalArgumentException("Manifest server harus berupa objek JSON")
        val packVersion = obj.intOrNull("packVersion")
            ?: throw IllegalArgumentException("Manifest tidak memiliki packVersion")
        require(packVersion >= 0) { "packVersion tidak valid" }
        val releaseNotes = obj.stringOrNull("releaseNotes").orEmpty()

        val botConfig = MinimalJson.asObject(obj["botConfig"])?.let { cfg ->
            RemoteFileArtifact(
                path = validatedRelativePath(cfg.stringOrNull("path")),
                sha256 = validatedSha256(cfg.stringOrNull("sha256")),
                sizeBytes = validatedSize(cfg.longOrNull("sizeBytes")),
            )
        }

        val templates = MinimalJson.asArray(obj["templates"]).orEmpty().map { item ->
            val t = MinimalJson.asObject(item)
                ?: throw IllegalArgumentException("Entri template manifest tidak valid")
            val id = t.stringOrNull("id").orEmpty()
            val displayProfile = t.stringOrNull("displayProfile").orEmpty()
            require(TEMPLATE_ID_PATTERN.matches(id)) { "ID template tidak valid: $id" }
            require(DISPLAY_PROFILE_PATTERN.matches(displayProfile)) {
                "Resolusi template tidak valid: $displayProfile"
            }
            RemoteTemplateArtifact(
                id = id,
                displayProfile = displayProfile,
                path = validatedRelativePath(t.stringOrNull("path")),
                sha256 = validatedSha256(t.stringOrNull("sha256")),
                sizeBytes = validatedSize(t.longOrNull("sizeBytes")),
            )
        }

        val apk = MinimalJson.asObject(obj["apk"])?.let { apkObj ->
            val versionCode = apkObj.longOrNull("versionCode")
                ?: throw IllegalArgumentException("APK manifest tidak memiliki versionCode")
            require(versionCode > 0L) { "versionCode APK tidak valid" }
            val versionName = apkObj.stringOrNull("versionName").orEmpty().ifBlank { versionCode.toString() }
            RemoteApkArtifact(
                versionCode = versionCode,
                versionName = versionName,
                path = validatedRelativePath(apkObj.stringOrNull("path")),
                sha256 = validatedSha256(apkObj.stringOrNull("sha256")),
                sizeBytes = validatedSize(apkObj.longOrNull("sizeBytes")),
            )
        }

        return UpdateManifest(
            packVersion = packVersion,
            releaseNotes = releaseNotes,
            botConfig = botConfig,
            templates = templates,
            apk = apk,
        )
    }

    private fun validatedRelativePath(raw: String?): String {
        val value = raw?.trim().orEmpty()
        require(value.startsWith("/") && !value.contains("..") && !value.contains('\\')) {
            "Path artefak manifest tidak valid: $raw"
        }
        return value
    }

    private fun validatedSha256(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        require(SHA256_PATTERN.matches(value)) { "Checksum SHA-256 manifest tidak valid" }
        return value
    }

    private fun validatedSize(raw: Long?): Long {
        val size = raw ?: throw IllegalArgumentException("Manifest tidak memiliki sizeBytes")
        require(size > 0L) { "Ukuran artefak manifest harus positif" }
        return size
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_MANIFEST_BYTES = 512 * 1024L
        const val MAX_CONFIG_BYTES = 256 * 1024L
        const val MAX_TEMPLATE_BYTES = 4 * 1024 * 1024L
        const val MAX_APK_BYTES = 120 * 1024 * 1024L
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val TEMPLATE_ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
        val DISPLAY_PROFILE_PATTERN = Regex("[0-9]{2,5}x[0-9]{2,5}")
    }
}
