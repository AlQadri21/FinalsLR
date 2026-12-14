package com.finals.lr.automation.bot

import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.domain.model.ScreenPoint
import java.util.Locale

/**
 * Penilaian teks OCR layar TEAM & klasifikasi layar recovery/error untuk mode REROLL.
 * Mengikuti aturan `judge.py` dan `flow.py` (`Rerol Master`).
 */
object RerollJudge {
    private val SAMPAH_TOKENS = setOf(
        "inuse", "inus", "expup", "lv", "lvl", "level", "max", "new",
        "equip", "equipped", "empty", "none", "gear", "team", "sortby",
    )
    private val NOT_NAME_REGEX = Regex("""^[\d\s/:.+-]+$""")
    private val LEVEL_LABEL_REGEX = Regex("""^lv\d""")
    private val WORD_PIECE_REGEX = Regex("""[a-z]{4,}""")
    private const val FUZZ_THRESHOLD = 0.78
    private const val MIN_NAME_LENGTH = 4
    private const val FORWARD_HEADER_STRIP_MAX_Y = 160

    /** Tombol maju berurutan prioritas; CANCEL/Disagree sengaja tidak termasuk. */
    val FORWARD_BUTTON_TOKENS: List<String> = listOf(
        "ok", "retry", "save", "agree", "confirm", "yes", "start", "next", "close",
        "skip", "touchscreen", "taptostart", "goon", "get", "gototeam", "oncemore",
    )

    private val LIAPP_ALERT_KEYS = setOf(
        "liappalert", "apihooking", "dlnotexist",
        "debugginghasbeendetected", "appwillbeterminated",
    )

    fun simplifyText(text: String): String =
        text.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

    /**
     * Cocokkan satu hasil OCR ke daftar target, tahan salah baca angka/huruf umum
     * (`1zuku` -> `izuku`, `Sh0to` -> `shoto`, `lzuku` -> `izuku`).
     */
    /** Cek SEMUA kandidat OCR TEAM sebelum vonis bukan-target. */
    fun matchAnyTarget(candidates: List<String>, targets: List<String>): String? =
        candidates.firstNotNullOfOrNull { matchTarget(it, targets) }

    fun matchTarget(ocrText: String?, targets: List<String>): String? {
        val raw = ocrText?.takeIf { it.isNotBlank() } ?: return null
        val s = simplifyText(raw)
        if (s.isEmpty()) return null
        val sNorm = if (s.count { it.isLetter() } >= 3) {
            s.map { ch ->
                when (ch) {
                    '0' -> 'o'
                    '1' -> 'i'
                    '5' -> 's'
                    else -> ch
                }
            }.joinToString("")
        } else {
            s
        }

        // Nama yang dikembalikan adalah ejaan target sebagaimana dicatat
        // pengguna di aplikasi; normalisasi hanya untuk pencocokan OCR.
        val normalizedTargets = targets.mapNotNull { target ->
            val cleaned = simplifyText(target)
            if (cleaned.isEmpty()) null else cleaned to target.trim()
        }

        for (candidate in listOf(s, sNorm).distinct()) {
            for ((targetClean, targetOut) in normalizedTargets) {
                if (targetClean in candidate) return targetOut
                if (targetClean.length < MIN_NAME_LENGTH) continue
                for (match in WORD_PIECE_REGEX.findAll(candidate)) {
                    if (sequenceSimilarityRatio(targetClean, match.value) >= FUZZ_THRESHOLD) {
                        return targetOut
                    }
                }
            }
        }
        return null
    }

    /** True bila teks layak dianggap kandidat nama Ranger di kartu TEAM. */
    fun isRangerCardCandidate(text: String, targets: List<String>): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (matchTarget(trimmed, targets) != null) return true
        val cleaned = simplifyText(trimmed)
        return cleaned.length >= MIN_NAME_LENGTH &&
            !NOT_NAME_REGEX.matches(trimmed) &&
            cleaned !in SAMPAH_TOKENS &&
            !LEVEL_LABEL_REGEX.containsMatchIn(cleaned)
    }

    /** Saring teks mentah OCR TEAM menjadi daftar nama Ranger rapi tanpa duplikat. */
    fun extractRangerNames(seenTexts: List<String>): List<String> {
        val result = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        for (raw in seenTexts) {
            val trimmed = raw.trim()
            if (trimmed.length < MIN_NAME_LENGTH || NOT_NAME_REGEX.matches(trimmed)) continue
            val key = simplifyText(trimmed)
            if (key.isEmpty() || key in SAMPAH_TOKENS || key in seenKeys || LEVEL_LABEL_REGEX.containsMatchIn(key)) {
                continue
            }
            seenKeys += key
            val formatted = if (trimmed == trimmed.uppercase(Locale.US) && trimmed.any { it.isLetter() }) {
                trimmed.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
            } else {
                trimmed
            }
            result += formatted
        }
        return result
    }

    /** Bentuk label folder aman untuk arsip `/sdcard/BackupLRS/<id>-<label>-<dd-mm>`. */
    fun sanitizeDiscardLabel(
        names: List<String>,
        defaultLabel: String = "non-target",
    ): String {
        val joined = names.joinToString("-") { it.trim() }
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-')
            .take(48)
            .trim('-')
        return if (joined.isNotEmpty() && joined.first().isLetterOrDigit()) joined else defaultLabel
    }

    fun collectOcrKeys(ocr: OcrResult): Set<String> {
        if (ocr.status != OcrStatus.SUCCESS && ocr.status != OcrStatus.AMBIGUOUS) {
            return emptySet()
        }
        val keys = mutableSetOf<String>()
        for (line in ocr.lines) {
            simplifyText(line.text).takeIf { it.isNotEmpty() }?.let { keys += it }
        }
        ocr.text?.split('\n')?.forEach { part ->
            simplifyText(part).takeIf { it.isNotEmpty() }?.let { keys += it }
        }
        ocr.candidates.forEach { cand ->
            simplifyText(cand).takeIf { it.isNotEmpty() }?.let { keys += it }
        }
        return keys
    }

    fun isLiappAlert(keys: Set<String>): Boolean =
        keys.any { key -> key in LIAPP_ALERT_KEYS || LIAPP_ALERT_KEYS.any { marker -> marker in key } }

    fun isAppleOauthScreen(keys: Set<String>): Boolean =
        keys.any { key ->
            key == "appleaccount" ||
                "useyourappleaccounttosignintolinerangers" in key
        }

    fun isOauthOnlyLoginScreen(keys: Set<String>): Boolean =
        keys.any { key -> "loginwithline" in key || "signinwithapple" in key }

    fun findOkLine(ocr: OcrResult): ScreenPoint? =
        ocr.lines.firstOrNull { simplifyText(it.text) == "ok" }?.let {
            ScreenPoint((it.left + it.right) / 2, it.centerY)
        }

    fun findForwardButton(ocr: OcrResult): Pair<String, ScreenPoint>? {
        if (ocr.status != OcrStatus.SUCCESS && ocr.status != OcrStatus.AMBIGUOUS) return null
        var bestIsHeaderStrip = true
        var bestPriority = Int.MAX_VALUE
        var bestY = Int.MIN_VALUE
        var bestLabel = ""
        var bestPoint: ScreenPoint? = null
        for (line in ocr.lines) {
            val rawCleaned = simplifyText(line.text)
            val cleaned = if (rawCleaned == "0k") "ok" else rawCleaned
            val idx = FORWARD_BUTTON_TOKENS.indexOf(cleaned)
            if (idx < 0) continue
            val isHeaderStrip = line.centerY < FORWARD_HEADER_STRIP_MAX_Y
            val better = bestPoint == null ||
                (!isHeaderStrip && bestIsHeaderStrip) ||
                (isHeaderStrip == bestIsHeaderStrip && idx < bestPriority) ||
                (isHeaderStrip == bestIsHeaderStrip && idx == bestPriority && line.centerY > bestY)
            if (better) {
                bestIsHeaderStrip = isHeaderStrip
                bestPriority = idx
                bestY = line.centerY
                bestLabel = line.text.trim()
                bestPoint = ScreenPoint((line.left + line.right) / 2, line.centerY)
            }
        }
        return bestPoint?.let { bestLabel to it }
    }

    /** Rasio kemiripan setara Python `difflib.SequenceMatcher.ratio()`. */
    internal fun sequenceSimilarityRatio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val total = a.length + b.length
        if (total == 0) return 1.0
        val matches = countMatchingChars(a, 0, a.length, b, 0, b.length)
        return (2.0 * matches) / total
    }

    private fun countMatchingChars(
        a: String,
        aStart: Int,
        aEnd: Int,
        b: String,
        bStart: Int,
        bEnd: Int,
    ): Int {
        if (aStart >= aEnd || bStart >= bEnd) return 0
        var bestLen = 0
        var bestI = aStart
        var bestJ = bStart
        val prev = IntArray(bEnd - bStart + 1)
        val curr = IntArray(bEnd - bStart + 1)
        for (i in aStart until aEnd) {
            val ch = a[i]
            for (j in bStart until bEnd) {
                val bIdx = j - bStart
                if (ch == b[j]) {
                    val run = prev[bIdx] + 1
                    curr[bIdx + 1] = run
                    if (run > bestLen) {
                        bestLen = run
                        bestI = i - run + 1
                        bestJ = j - run + 1
                    }
                } else {
                    curr[bIdx + 1] = 0
                }
            }
            System.arraycopy(curr, 0, prev, 0, curr.size)
        }
        if (bestLen == 0) return 0
        return bestLen +
            countMatchingChars(a, aStart, bestI, b, bStart, bestJ) +
            countMatchingChars(a, bestI + bestLen, aEnd, b, bestJ + bestLen, bEnd)
    }
}
