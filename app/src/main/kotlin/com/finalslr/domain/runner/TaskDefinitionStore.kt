package com.finals.lr.domain.runner

import com.finals.lr.automation.template.DEFAULT_MATCH_CONFIDENCE
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.UUID

interface TaskDefinitionStore {
    fun load(): List<TaskDefinition>
    fun save(definitions: List<TaskDefinition>)
}

class FileTaskDefinitionStore(
    private val file: File,
) : TaskDefinitionStore {
    override fun load(): List<TaskDefinition> {
        if (!file.isFile) return emptyList()
        val properties = Properties()
        FileInputStream(file).use { stream ->
            InputStreamReader(stream, StandardCharsets.UTF_8).use(properties::load)
        }
        val taskCount = properties.getProperty("task.count")?.toIntOrNull() ?: return emptyList()
        require(taskCount >= 0) { "Invalid task count" }
        val definitions = mutableListOf<TaskDefinition>()
        for (i in 0 until taskCount) {
            val prefix = "task.$i"
            val taskType = TaskType.valueOf(requireProp(properties, "$prefix.type"))
            val confirm = requireProp(properties, "$prefix.confirm")
            val actionCount = requireProp(properties, "$prefix.action.count").toInt()
            require(actionCount > 0) { "Task must include at least one action" }
            val actions = mutableListOf<TemplateAction>()
            for (j in 0 until actionCount) {
                val actionPrefix = "$prefix.action.$j"
                actions += TemplateAction(
                    id = requireProp(properties, "$actionPrefix.id"),
                    templateId = requireProp(properties, "$actionPrefix.templateId"),
                    tapOffset = ScreenPoint(
                        x = requireProp(properties, "$actionPrefix.offsetX").toInt(),
                        y = requireProp(properties, "$actionPrefix.offsetY").toInt(),
                    ),
                    minConfidence = properties.getProperty("$actionPrefix.minConfidence")
                        ?.toFloatOrNull() ?: DEFAULT_MATCH_CONFIDENCE,
                    timeoutMs = requireProp(properties, "$actionPrefix.timeoutMs").toLong(),
                    retryLimit = requireProp(properties, "$actionPrefix.retryLimit").toInt(),
                )
            }
            definitions += TaskDefinition(
                taskType = taskType,
                actions = actions,
                expectedConfirmationText = confirm,
            )
        }
        return definitions
    }

    override fun save(definitions: List<TaskDefinition>) {
        require(definitions.map { it.taskType }.distinct().size == definitions.size) {
            "Task types must not be repeated"
        }
        val parent = file.parentFile
        require(parent == null || parent.isDirectory || parent.mkdirs()) {
            "Could not create task definition directory"
        }
        val properties = Properties()
        properties.setProperty("task.count", definitions.size.toString())
        definitions.forEachIndexed { i, definition ->
            val prefix = "task.$i"
            properties.setProperty("$prefix.type", definition.taskType.name)
            properties.setProperty("$prefix.confirm", definition.expectedConfirmationText)
            properties.setProperty("$prefix.action.count", definition.actions.size.toString())
            definition.actions.forEachIndexed { j, action ->
                val actionPrefix = "$prefix.action.$j"
                properties.setProperty("$actionPrefix.id", action.id)
                properties.setProperty("$actionPrefix.templateId", action.templateId)
                properties.setProperty("$actionPrefix.offsetX", action.tapOffset.x.toString())
                properties.setProperty("$actionPrefix.offsetY", action.tapOffset.y.toString())
                properties.setProperty("$actionPrefix.minConfidence", action.minConfidence.toString())
                properties.setProperty("$actionPrefix.timeoutMs", action.timeoutMs.toString())
                properties.setProperty("$actionPrefix.retryLimit", action.retryLimit.toString())
            }
        }
        val temporary = File(file.parentFile, ".${file.name}-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                val writer = OutputStreamWriter(stream, StandardCharsets.UTF_8)
                properties.store(writer, null)
                writer.flush()
                stream.fd.sync()
            }
            check(temporary.renameTo(file)) { "Could not atomically persist task definitions" }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun requireProp(properties: Properties, key: String): String =
        requireNotNull(properties.getProperty(key)) { "Missing task property: $key" }
}
