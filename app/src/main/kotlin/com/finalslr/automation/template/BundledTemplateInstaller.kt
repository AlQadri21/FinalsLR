package com.finals.lr.automation.template

import com.finals.lr.domain.model.DisplayProfiles

import android.content.Context

object BundledTemplateInstaller {
    private const val ASSET_ROOT = "templates"
    const val LANDSCAPE_PROFILE = DisplayProfiles.LANDSCAPE_PROFILE

    fun ensureInstalled(context: Context, repository: TemplateRepository) {
        val assetManager = context.assets
        val files = runCatching {
            assetManager.list("$ASSET_ROOT/$LANDSCAPE_PROFILE").orEmpty()
        }.getOrDefault(emptyArray())

        files.filter { it.endsWith(".png") }.forEach { fileName ->
            val id = fileName.removeSuffix(".png")
            if (repository.find(id, LANDSCAPE_PROFILE) != null) return@forEach
            runCatching {
                assetManager.open("$ASSET_ROOT/$LANDSCAPE_PROFILE/$fileName").use { stream ->
                    repository.store(id, LANDSCAPE_PROFILE, stream.readBytes())
                }
            }
        }
    }
}
