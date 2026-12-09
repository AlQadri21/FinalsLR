package com.finals.lr.automation.bot

import android.content.Context
import android.graphics.Rect
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.update.MinimalJson

/** Satu rule dari rules.json pack reroll James (urutan = prioritas). */
data class RerollRule(
    val index: Int,
    val templateId: String,
    val hasTemplate: Boolean,
    val actionName: String,
    val cooldownMs: Long,
    val once: Boolean,
    val repeatable: Boolean,
    val threshold: Float = 0.85f,
    val roi: Rect? = null,
    val fixedTap: ScreenPoint? = null,
    val aboveOverlay: Boolean = false,
)

/** Spesifikasi template non-rule dari pack-manifest.json (mis. quest_1_3, gacha_ticket_cost). */
data class RerollTemplateSpec(
    val id: String,
    val threshold: Float = 0.85f,
    val roi: Rect? = null,
    val box: PixelBox? = null,
)

/**
 * Isi pack reroll 2340x1080: rules berurutan prioritas, geometri titik/ROI,
 * spesifikasi template manifest, target ranger, dan kebijakan backup.
 */
data class RerollPack(
    val rules: List<RerollRule>,
    val targets: List<String>,
    val geometryPoints: Map<String, ScreenPoint>,
    val geometryValues: Map<String, Int>,
    val geometryPointLists: Map<String, List<ScreenPoint>>,
    val geometryRects: Map<String, Rect>,
    val termsFallbackTaps: List<ScreenPoint>,
    val geometryBoxes: Map<String, PixelBox> = emptyMap(),
    val templateSpecs: Map<String, RerollTemplateSpec> = emptyMap(),
    val targetBackupDir: String = "/sdcard/BackupLR",
    val discardBackupDir: String = "/sdcard/BackupLRS",
) {
    fun point(name: String): ScreenPoint? = geometryPoints[name]
    fun value(name: String): Int? = geometryValues[name]
    fun pointList(name: String): List<ScreenPoint> = geometryPointLists[name].orEmpty()
    fun rect(name: String): Rect? = geometryRects[name]
    fun box(name: String): PixelBox? = geometryBoxes[name] ?: geometryRects[name]?.toValidPixelBox()
    fun intPair(name: String): Pair<Int, Int>? = geometryPoints[name]?.let { it.x to it.y }
    fun templateSpec(id: String): RerollTemplateSpec? = templateSpecs[id]

    companion object {
        fun parse(rulesJson: String, geometriJson: String, manifestJson: String): RerollPack {
            val rulesRoot = MinimalJson.asObject(MinimalJson.parse(rulesJson))
                ?: throw IllegalArgumentException("rules.json tidak valid")
            val rules = MinimalJson.asArray(rulesRoot["rules"]).orEmpty().mapNotNull { item ->
                val obj = MinimalJson.asObject(item) ?: return@mapNotNull null
                RerollRule(
                    index = obj.long("index")?.toInt() ?: return@mapNotNull null,
                    templateId = obj.string("templateId") ?: return@mapNotNull null,
                    hasTemplate = obj["hasTemplate"] as? Boolean ?: false,
                    actionName = obj.string("actionName") ?: "tap_match_center",
                    cooldownMs = obj.long("cooldownMs") ?: 1_000L,
                    once = obj["once"] as? Boolean ?: false,
                    repeatable = obj["repeatable"] as? Boolean ?: false,
                    threshold = (obj["threshold"] as? Number)?.toFloat() ?: 0.85f,
                    roi = obj.rect("roi"),
                    fixedTap = obj.point("fixedTap"),
                    aboveOverlay = obj["aboveOverlay"] as? Boolean ?: false,
                )
            }.sortedBy { it.index }

            val geoRoot = MinimalJson.asObject(MinimalJson.parse(geometriJson))
                ?: throw IllegalArgumentException("geometri.json tidak valid")
            val points = mutableMapOf<String, ScreenPoint>()
            val values = mutableMapOf<String, Int>()
            val pointLists = mutableMapOf<String, List<ScreenPoint>>()
            val rects = mutableMapOf<String, Rect>()
            val boxes = mutableMapOf<String, PixelBox>()
            for (item in MinimalJson.asArray(geoRoot["items"]).orEmpty()) {
                val obj = MinimalJson.asObject(item) ?: continue
                val name = obj.string("nama") ?: continue
                when (val nilai = obj["nilai"]) {
                    is Number -> values[name] = nilai.toInt()
                    is List<*> -> {
                        val numbers = nilai.filterIsInstance<Number>().map { it.toInt() }
                        when {
                            numbers.size == 2 && nilai.all { it is Number } ->
                                points[name] = ScreenPoint(numbers[0], numbers[1])
                            numbers.size == 4 && nilai.all { it is Number } -> {
                                val x = numbers[0]
                                val y = numbers[1]
                                val right = x + numbers[2]
                                val bottom = y + numbers[3]
                                rects[name] = Rect(x, y, right, bottom)
                                boxes[name] = PixelBox(x, y, right, bottom)
                            }
                            nilai.all { it is List<*> } -> pointLists[name] = nilai.mapNotNull { pair ->
                                val coords = (pair as List<*>).filterIsInstance<Number>()
                                if (coords.size == 2) {
                                    ScreenPoint(coords[0].toInt(), coords[1].toInt())
                                } else {
                                    null
                                }
                            }
                        }
                    }
                }
            }
            val termsFallback = MinimalJson.asObject(geoRoot["termsFallbackPortrait"])
            val termsTaps = MinimalJson.asArray(termsFallback?.get("taps")).orEmpty().mapNotNull { pair ->
                val coords = MinimalJson.asArray(pair)?.filterIsInstance<Number>().orEmpty()
                if (coords.size == 2) ScreenPoint(coords[0].toInt(), coords[1].toInt()) else null
            }

            val manifestRoot = MinimalJson.asObject(MinimalJson.parse(manifestJson))
                ?: throw IllegalArgumentException("pack-manifest.json tidak valid")
            val targets = MinimalJson.asArray(manifestRoot["targets"]).orEmpty()
                .filterIsInstance<String>()
                .map { it.lowercase() }
                .ifEmpty { listOf("izuku", "katsuki", "shoto") }

            val backupPolicy = MinimalJson.asObject(manifestRoot["backupPolicy"])
            val targetBackupDir = backupPolicy?.string("targetRemoteDir")?.takeIf { it.isNotBlank() }
                ?: "/sdcard/BackupLR"
            val discardBackupDir = backupPolicy?.string("discardRemoteDir")?.takeIf { it.isNotBlank() }
                ?: "/sdcard/BackupLRS"

            val templateSpecs = mutableMapOf<String, RerollTemplateSpec>()
            for (item in MinimalJson.asArray(manifestRoot["templates"]).orEmpty()) {
                val obj = MinimalJson.asObject(item) ?: continue
                val id = obj.string("id") ?: continue
                templateSpecs[id] = RerollTemplateSpec(
                    id = id,
                    threshold = (obj["threshold"] as? Number)?.toFloat() ?: 0.85f,
                    roi = obj.rect("roi"),
                    box = obj.pixelBox("roi"),
                )
            }

            return RerollPack(
                rules = rules,
                targets = targets,
                geometryPoints = points,
                geometryValues = values,
                geometryPointLists = pointLists,
                geometryRects = rects,
                termsFallbackTaps = termsTaps,
                geometryBoxes = boxes,
                templateSpecs = templateSpecs,
                targetBackupDir = targetBackupDir,
                discardBackupDir = discardBackupDir,
            )
        }

        /** Baca pack yang dibundel di assets/reroll/. */
        fun loadBundled(context: Context): RerollPack {
            fun asset(name: String): String =
                context.assets.open("reroll/$name").bufferedReader().use { it.readText() }
            return parse(asset("rules.json"), asset("geometri.json"), asset("pack-manifest.json"))
        }
    }
}

private fun Rect.toValidPixelBox(): PixelBox? =
    if (right > left && bottom > top) PixelBox(left, top, right, bottom) else null

private fun Map<String, Any?>.string(key: String): String? = this[key] as? String

private fun Map<String, Any?>.long(key: String): Long? = (this[key] as? Number)?.toLong()

private fun Map<String, Any?>.point(key: String): ScreenPoint? {
    val coords = MinimalJson.asArray(this[key])?.filterIsInstance<Number>().orEmpty()
    return if (coords.size == 2) ScreenPoint(coords[0].toInt(), coords[1].toInt()) else null
}

private fun Map<String, Any?>.rect(key: String): Rect? {
    val coords = MinimalJson.asArray(this[key])?.filterIsInstance<Number>().orEmpty()
    if (coords.size != 4) return null
    val x = coords[0].toInt()
    val y = coords[1].toInt()
    return Rect(x, y, x + coords[2].toInt(), y + coords[3].toInt())
}

private fun Map<String, Any?>.pixelBox(key: String): PixelBox? {
    val coords = MinimalJson.asArray(this[key])?.filterIsInstance<Number>().orEmpty()
    if (coords.size != 4) return null
    val x = coords[0].toInt()
    val y = coords[1].toInt()
    return PixelBox(x, y, x + coords[2].toInt(), y + coords[3].toInt())
}
