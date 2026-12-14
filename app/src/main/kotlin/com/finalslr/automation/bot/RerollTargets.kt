package com.finals.lr.automation.bot

import java.util.Locale

/**
 * Nama target reroll yang diedit James di aplikasi.
 *
 * Daftar ini milik pengguna, bukan milik pack/bot-config OTA: disimpan lokal
 * dan tidak ditimpa update APK maupun sinkron Bot Pack. Pack hanya memberi
 * nilai awal selama James belum pernah mengeditnya.
 */
object RerollTargetNames {
    val DEFAULT: List<String> = listOf("izuku", "katsuki", "shoto")
    const val MAX_TARGETS = 20
    const val MAX_NAME_LENGTH = 40

    /**
     * Rapikan daftar nama: spasi berlebih dibuang, nama kosong/tanpa huruf
     * dibuang, duplikat (beda huruf besar/kecil atau tanda baca) digabung.
     * Urutan dan ejaan pertama yang ditulis pengguna dipertahankan.
     */
    fun normalize(raw: List<String>): List<String> {
        val result = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        for (item in raw) {
            val cleaned = item.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH).trim()
            if (cleaned.count { it.isLetterOrDigit() } < 2) continue
            val key = RerollJudge.simplifyText(cleaned)
            if (key.isEmpty() || !seenKeys.add(key)) continue
            result += cleaned
            if (result.size >= MAX_TARGETS) break
        }
        return result
    }

    /** Satu nama dari isian dialog; null bila tidak layak jadi target. */
    fun normalizeOne(raw: String): String? = normalize(listOf(raw)).firstOrNull()

    fun encode(targets: List<String>): String = normalize(targets).joinToString("\n")

    fun decode(stored: String): List<String> = normalize(stored.lines())

    /**
     * Label folder backup aman dari nama target yang cocok, mis.
     * "Izuku Midoriya" -> "izuku-midoriya". Tidak pernah kosong.
     */
    fun backupLabel(targetName: String): String {
        val label = targetName.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(48)
            .trim('-')
        return label.ifBlank { "target" }
    }
}

/**
 * Simpan/muat daftar target lewat pasangan baca/tulis sederhana agar mudah
 * diuji tanpa Android. Di aplikasi pasangan itu adalah SharedPreferences
 * lokal `finalslr_local`, terpisah dari bot-config dan pack OTA.
 *
 * Kunci belum pernah ditulis = belum pernah diedit, pakai bawaan pack.
 * Kunci sudah ditulis (termasuk daftar kosong) = pilihan James, dipakai
 * apa adanya; daftar kosong ditolak engine saat REROLL dimulai.
 */
class RerollTargetStore(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
) {
    fun load(defaults: List<String> = RerollTargetNames.DEFAULT): List<String> {
        val stored = read() ?: return RerollTargetNames.normalize(defaults)
            .ifEmpty { RerollTargetNames.DEFAULT }
        return RerollTargetNames.decode(stored)
    }

    fun save(targets: List<String>): List<String> {
        val normalized = RerollTargetNames.normalize(targets)
        write(RerollTargetNames.encode(normalized))
        return normalized
    }

    /** Kembali ke target bawaan pack. */
    fun clear() = write(null)

    fun isCustomized(): Boolean = read() != null
}
