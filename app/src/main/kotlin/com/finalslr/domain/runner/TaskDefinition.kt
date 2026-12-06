package com.finals.lr.domain.runner

import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.TaskType

data class TaskDefinition(
    val taskType: TaskType,
    val actions: List<TemplateAction>,
    val expectedConfirmationText: String,
) {
    init {
        require(actions.isNotEmpty()) { "Task definition must include at least one action" }
        require(expectedConfirmationText.isNotBlank()) {
            "Task definition must include positive OCR confirmation text"
        }
    }
}
