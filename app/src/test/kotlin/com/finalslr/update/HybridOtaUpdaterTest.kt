package com.finals.lr.update

import com.finals.lr.automation.template.TemplateRepository
import com.finals.lr.domain.model.BotMode
import com.finals.lr.data.vault.Sha256Hasher
import com.finals.lr.platform.root.InstallApkUpdate
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootResult
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class HybridOtaUpdaterTest {
    @Test
    fun minimalJsonParsesNestedObjectsArraysNumbersBooleansAndEscapes() {
        val raw = """
            {
              "packVersion": 3,
              "notes": "Line 1\nLine \"2\"\u0021",
              "enabled": true,
              "ratio": 0.82,
              "optional": null,
              "tags": ["a", "b"]
            }
        """.trimIndent()

        val obj = MinimalJson.asObject(MinimalJson.parse(raw))!!

        assertEquals(3, obj.intOrNull("packVersion"))
        assertEquals("Line 1\nLine \"2\"!", obj.stringOrNull("notes"))
        assertEquals(true, obj["enabled"])
        assertEquals(0.82, obj["ratio"] as Double, 0.0001)
        assertNull(obj["optional"])
        assertEquals(listOf("a", "b"), MinimalJson.asArray(obj["tags"]))
    }

    @Test
    fun urlValidatorAllowsHttpsAndPrivateLanHttpAndRejectsPublicHttpAndUserInfo() {
        assertEquals(
            "https://updates.example.com/finalslr",
            UpdateUrlValidator.normalizeAndValidate("https://updates.example.com/finalslr/"),
        )
        assertEquals(
            "http://192.168.1.4:8787",
            UpdateUrlValidator.normalizeAndValidate("http://192.168.1.4:8787/"),
        )
        assertEquals(
            "http://localhost:8787",
            UpdateUrlValidator.normalizeAndValidate("http://localhost:8787"),
        )

        for (bad in listOf(
            "",
            "http://updates.example.com:8787",
            "ftp://192.168.1.4:8787",
            "https://user:pass@updates.example.com",
            "https://updates.example.com?foo=bar",
            "https://updates.example.com/a/../b",
        )) {
            assertThrows<IllegalArgumentException> {
                UpdateUrlValidator.normalizeAndValidate(bad)
            }
        }
    }

    @Test
    fun remoteBotConfigStoreParsesValidJsonAndRejectsOutOfBoundsValues() {
        val tempDir = Files.createTempDirectory("finalslr-cfg-test").toFile()
        try {
            val store = RemoteBotConfigStore(File(tempDir, "bot-config.json"))
            val validBytes = """
                {
                  "mode": "NEW",
                  "pollIntervalMs": 140,
                  "tapToStartConfidence": 0.81,
                  "autoAcceptTerms": false,
                  "termsCheckboxDelayMs": 450,
                  "postSwapLaunchDelayMs": 2000,
                  "interProfileDelayMs": 5500,
                  "maxConsecutiveNetworkErrors": 4,
                  "extraNetworkErrorKeywords": [" Maintenance ", "Timeout Code: 503"]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)

            val saved = store.saveValidated(validBytes)
            val loaded = store.load()

            assertNotNull(loaded)
            assertEquals(BotMode.NEW, saved.autoBot.mode)
            assertEquals(140L, saved.autoBot.pollIntervalMs)
            assertEquals(0.81f, loaded!!.autoBot.tapToStartConfidence, 0.0001f)
            assertFalse(loaded.autoBot.autoAcceptTerms)
            assertEquals(450L, loaded.autoBot.termsCheckboxDelayMs)
            assertEquals(2000L, loaded.autoBot.postSwapLaunchDelayMs)
            assertEquals(5500L, loaded.pacing.interProfileDelayMs)
            assertEquals(4, loaded.pacing.maxConsecutiveNetworkErrors)
            assertEquals(listOf("maintenance", "timeout code: 503"), loaded.extraNetworkErrorKeywords)

            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"mode": "DAILY"}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"mode": 3}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"pollIntervalMs": 5}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"tapToStartConfidence": 1.25}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"autoAcceptTerms": "yes"}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"termsCheckboxDelayMs": 50}""".toByteArray())
            }
            assertThrows<IllegalArgumentException> {
                store.saveValidated("""{"postSwapLaunchDelayMs": 30000}""".toByteArray())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun syncBotPackStoresVerifiedArtifactsAndFailsClosedOnSha256Mismatch() = runBlocking {
        val tempDir = Files.createTempDirectory("finalslr-pack-test").toFile()
        try {
            val templatesRepo = TemplateRepository(File(tempDir, "templates"))
            val configStore = RemoteBotConfigStore(File(tempDir, "bot-config.json"))
            val settingsStore = MemorySettingsStore(UpdateSettings(serverUrl = "http://192.168.1.4:8787"))
            val otaDir = File(tempDir, "ota")

            val configBytes = """{"pollIntervalMs":150,"interProfileDelayMs":3000}""".toByteArray()
            val tplBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val cfgHash = Sha256Hasher.hash(configBytes)
            val tplHash = Sha256Hasher.hash(tplBytes)

            val manifestJson = """
                {
                  "packVersion": 2,
                  "releaseNotes": "Faster poll + new popup X",
                  "botConfig": { "path": "/bot-config.json", "sha256": "$cfgHash", "sizeBytes": ${configBytes.size} },
                  "templates": [
                    { "id": "popup-x-v2", "displayProfile": "2340x1080", "path": "/templates/2340x1080/popup-x-v2.png", "sha256": "$tplHash", "sizeBytes": ${tplBytes.size} }
                  ],
                  "apk": null
                }
            """.trimIndent()

            val http = FakeHttpClient(
                mapOf(
                    "http://192.168.1.4:8787/manifest.json" to manifestJson.toByteArray(),
                    "http://192.168.1.4:8787/bot-config.json" to configBytes,
                    "http://192.168.1.4:8787/templates/2340x1080/popup-x-v2.png" to tplBytes,
                ),
            )
            val shell = RecordingRootShell()
            val updater = HybridOtaUpdater(
                httpClient = http,
                templateRepository = templatesRepo,
                remoteConfigStore = configStore,
                settingsStore = settingsStore,
                rootShell = shell,
                otaApkDirectory = otaDir,
                clockMillis = { 999_000L },
            )

            // First test fail-closed when template hash is wrong on a separate clean repo
            val tamperedRepoDir = File(tempDir, "tampered")
            val tamperedConfigStore = RemoteBotConfigStore(File(tamperedRepoDir, "bot-config.json"))
            val tamperedTemplatesRepo = TemplateRepository(File(tamperedRepoDir, "templates"))
            val tamperedSettings = MemorySettingsStore(UpdateSettings(serverUrl = "http://192.168.1.4:8787"))
            val badManifest = updater.parseManifest(
                manifestJson.replace(tplHash, "0".repeat(64)),
            )
            val tamperedUpdater = HybridOtaUpdater(
                httpClient = http,
                templateRepository = tamperedTemplatesRepo,
                remoteConfigStore = tamperedConfigStore,
                settingsStore = tamperedSettings,
                rootShell = shell,
                otaApkDirectory = File(tamperedRepoDir, "ota"),
            )
            var mismatchThrown = false
            try {
                tamperedUpdater.syncBotPack(badManifest)
            } catch (_: IllegalArgumentException) {
                mismatchThrown = true
            }
            assertTrue(mismatchThrown)
            assertNull(tamperedConfigStore.load())
            assertTrue(tamperedTemplatesRepo.list("2340x1080").isEmpty())
            assertEquals(0, tamperedSettings.load().installedPackVersion)

            // Now test happy path check + sync
            val check = updater.checkForUpdates(currentApkVersionCode = 1L)
            assertTrue(check.packUpdateAvailable)
            assertFalse(check.apkUpdateAvailable)

            val sync = updater.syncBotPack(check.manifest)
            assertEquals(2, sync.packVersion)
            assertTrue(sync.updatedConfig)
            assertEquals(1, sync.updatedTemplatesCount)
            assertEquals(150L, configStore.load()!!.autoBot.pollIntervalMs)
            assertNotNull(templatesRepo.find("popup-x-v2", "2340x1080"))
            assertEquals(2, settingsStore.load().installedPackVersion)
            assertEquals(999_000L, settingsStore.load().lastSyncedAtEpochMillis)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadAndInstallApkVerifiesSha256CleansTempFileAndRejectsTampering() = runBlocking {
        val tempDir = Files.createTempDirectory("finalslr-apk-ota").toFile()
        try {
            val otaDir = File(tempDir, "Android/data/com.finals.lr/files/ota-updates").also { it.mkdirs() }
            // Bypass canonical /sdcard check in unit test by only inspecting RootCommand or using InstallApkUpdate path check:
            // Wait: InstallApkUpdate checks ^(/sdcard|/storage/emulated/0)/... so verify tampering first without reaching shell,
            // and verify RootCommand check with valid fake shell path OR subclass check cleanly.
            val apkBytes = "MOCK_APK_BYTES_FOR_HASH_CHECK".toByteArray()
            val expectedHash = Sha256Hasher.hash(apkBytes)
            val http = FakeHttpClient(
                mapOf("http://192.168.1.4:8787/apk/latest.apk" to apkBytes),
            )
            val shell = RecordingRootShell()
            val updater = HybridOtaUpdater(
                httpClient = http,
                templateRepository = TemplateRepository(File(tempDir, "tpl")),
                remoteConfigStore = RemoteBotConfigStore(File(tempDir, "bot-config.json")),
                settingsStore = MemorySettingsStore(UpdateSettings(serverUrl = "http://192.168.1.4:8787")),
                rootShell = shell,
                otaApkDirectory = otaDir,
            )

            // Tampered SHA-256 must fail closed BEFORE calling rootShell, and delete temp file
            val badResult = updater.downloadAndInstallApk(
                RemoteApkArtifact(
                    versionCode = 2L,
                    versionName = "0.2.0",
                    path = "/apk/latest.apk",
                    sha256 = "f".repeat(64),
                    sizeBytes = apkBytes.size.toLong(),
                ),
            )
            assertFalse(badResult.succeeded)
            assertTrue(shell.commands.isEmpty())
            assertTrue(otaDir.listFiles().orEmpty().isEmpty())

            // Size mismatch also fails closed and deletes temp file
            val badSizeResult = updater.downloadAndInstallApk(
                RemoteApkArtifact(
                    versionCode = 2L,
                    versionName = "0.2.0",
                    path = "/apk/latest.apk",
                    sha256 = expectedHash,
                    sizeBytes = apkBytes.size.toLong() + 10L,
                ),
            )
            assertFalse(badSizeResult.succeeded)
            assertTrue(shell.commands.isEmpty())
            assertTrue(otaDir.listFiles().orEmpty().isEmpty())

            // Happy path with verified SHA-256 must run InstallApkUpdate and still clean temp file
            val happyUpdater = HybridOtaUpdater(
                httpClient = http,
                templateRepository = TemplateRepository(File(tempDir, "tpl")),
                remoteConfigStore = RemoteBotConfigStore(File(tempDir, "bot-config.json")),
                settingsStore = MemorySettingsStore(UpdateSettings(serverUrl = "http://192.168.1.4:8787")),
                rootShell = shell,
                otaApkDirectory = otaDir,
                installCommandFactory = {
                    InstallApkUpdate("/sdcard/Android/data/com.finals.lr/files/ota-updates/finalslr-v2.apk")
                },
            )
            val okResult = happyUpdater.downloadAndInstallApk(
                RemoteApkArtifact(
                    versionCode = 2L,
                    versionName = "0.2.0",
                    path = "/apk/latest.apk",
                    sha256 = expectedHash,
                    sizeBytes = apkBytes.size.toLong(),
                ),
            )
            assertTrue(okResult.succeeded)
            assertEquals(1, shell.commands.size)
            assertTrue(shell.commands.single() is InstallApkUpdate)
            assertTrue(otaDir.listFiles().orEmpty().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun authorizationOnlySentToSameSchemeAndHostOnRedirect() {
        assertTrue(OtaRedirectPolicy.shouldSendAuthorization(
            "https://updates.example.com/manifest.json",
            "https://updates.example.com/templates/a.png",
        ))
        assertFalse(OtaRedirectPolicy.shouldSendAuthorization(
            "https://updates.example.com/manifest.json",
            "https://cdn.example.net/templates/a.png",
        ))
        assertFalse(OtaRedirectPolicy.shouldSendAuthorization(
            "https://updates.example.com/manifest.json",
            "http://updates.example.com/templates/a.png",
        ))
        assertFalse(OtaRedirectPolicy.shouldSendAuthorization(
            "https://updates.example.com/manifest.json",
            "https://updates.example.com.evil.test/a.png",
        ))
    }

    @Test
    fun syncRejectsPackDowngradeButAllowsSameVersionResync() = runBlocking {
        val tempDir = Files.createTempDirectory("finalslr-ota-downgrade").toFile()
        try {
            val settings = MemorySettingsStore(
                UpdateSettings(serverUrl = "http://192.168.1.4:8787", installedPackVersion = 5),
            )
            val updater = HybridOtaUpdater(
                httpClient = FakeHttpClient(emptyMap()),
                templateRepository = TemplateRepository(File(tempDir, "tpl")),
                remoteConfigStore = RemoteBotConfigStore(File(tempDir, "bot-config.json")),
                settingsStore = settings,
                rootShell = RecordingRootShell(),
                otaApkDirectory = File(tempDir, "ota"),
            )
            var downgradeThrown = false
            try {
                updater.syncBotPack(UpdateManifest(4, "", null, emptyList(), null))
            } catch (_: IllegalArgumentException) {
                downgradeThrown = true
            }
            assertTrue(downgradeThrown)
            assertEquals(5, settings.load().installedPackVersion)
            // Re-sync versi sama boleh.
            val resync = updater.syncBotPack(UpdateManifest(5, "", null, emptyList(), null))
            assertEquals(5, resync.packVersion)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun manifestRejectsDuplicateTemplateIdsAndOversizedStaging() {
        val tempDir = Files.createTempDirectory("finalslr-ota-staging").toFile()
        try {
            val updater = HybridOtaUpdater(
                httpClient = FakeHttpClient(emptyMap()),
                templateRepository = TemplateRepository(File(tempDir, "tpl")),
                remoteConfigStore = RemoteBotConfigStore(File(tempDir, "bot-config.json")),
                settingsStore = MemorySettingsStore(UpdateSettings(serverUrl = "http://192.168.1.4:8787")),
                rootShell = RecordingRootShell(),
                otaApkDirectory = File(tempDir, "ota"),
            )
            val hash = "a".repeat(64)
            fun tpl(id: String, size: Long = 10L) =
                """{"id":"$id","displayProfile":"2340x1080","path":"/templates/2340x1080/$id.png","sha256":"$hash","sizeBytes":$size}"""
            assertThrows<IllegalArgumentException> {
                updater.parseManifest(
                    """{"packVersion":1,"templates":[${tpl("dup")},${tpl("dup")}]}""",
                )
            }
            // Total deklarasi > 64 MiB ditolak sebelum unduhan.
            val many = (1..17).joinToString(",") { tpl("t$it", 4L * 1024 * 1024) }
            assertThrows<IllegalArgumentException> {
                updater.parseManifest("""{"packVersion":1,"templates":[$many]}""")
            }
            // Jumlah > 256 ditolak.
            val tooMany = (1..257).joinToString(",") { tpl("x$it") }
            assertThrows<IllegalArgumentException> {
                updater.parseManifest("""{"packVersion":1,"templates":[$tooMany]}""")
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class MemorySettingsStore(private var value: UpdateSettings) : UpdateSettingsStore {
        override fun load(): UpdateSettings = value
        override fun save(settings: UpdateSettings) {
            value = settings
        }
    }

    private class FakeHttpClient(
        private val responses: Map<String, ByteArray>,
    ) : UpdateHttpClient {
        override suspend fun getBytes(url: String, bearerToken: String?, maxBytes: Long, basePath: String?): ByteArray =
            responses[url] ?: error("404: $url")

        override suspend fun downloadToFile(
            url: String,
            bearerToken: String?,
            destination: File,
            maxBytes: Long,
            basePath: String?,
        ): Long {
            val data = responses[url] ?: error("404: $url")
            destination.writeBytes(data)
            return data.size.toLong()
        }
    }

    private class RecordingRootShell : RootShell {
        val commands = mutableListOf<RootCommand>()
        override suspend fun execute(command: RootCommand): RootResult {
            commands += command
            return RootResult(exitCode = 0, output = "Success")
        }
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            assertTrue("Expected ${T::class.java.simpleName}, got ${error::class.java.simpleName}", error is T)
            return
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
