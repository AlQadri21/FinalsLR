package com.finals.lr.domain

import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.FileTaskDefinitionStore
import com.finals.lr.domain.runner.TaskDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TaskDefinitionStoreTest {
    @Test
    fun roundTripsMultipleTaskDefinitionsAtomically() {
        val dir = Files.createTempDirectory("finalslr-tasks").toFile()
        try {
            val store = FileTaskDefinitionStore(dir.resolve("task-definitions.properties"))
            assertTrue(store.load().isEmpty())

            val expected = listOf(
                TaskDefinition(
                    taskType = TaskType.DAILY_LOGIN,
                    actions = listOf(
                        TemplateAction(
                            id = "tap-daily",
                            templateId = "daily-login-btn",
                            tapOffset = ScreenPoint(4, -6),
                            minConfidence = 0.92f,
                            timeoutMs = 5_000L,
                            retryLimit = 3,
                        ),
                    ),
                    expectedConfirmationText = "CLAIMED",
                ),
                TaskDefinition(
                    taskType = TaskType.MISSIONS,
                    actions = listOf(
                        TemplateAction("open-missions", "missions-tab", ScreenPoint(0, 0), 0.90f, 3_000L, 1),
                        TemplateAction("claim-all", "missions-claim-all", ScreenPoint(0, 0), 0.91f, 4_000L, 2),
                    ),
                    expectedConfirmationText = "MISSION COMPLETE",
                ),
            )

            store.save(expected)
            assertEquals(expected, store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateTaskTypes() {
        val dir = Files.createTempDirectory("finalslr-tasks").toFile()
        try {
            val store = FileTaskDefinitionStore(dir.resolve("task-definitions.properties"))
            val item = TaskDefinition(
                taskType = TaskType.EVENTS,
                actions = listOf(TemplateAction("a1", "t1", ScreenPoint(0, 0), timeoutMs = 1_000L, retryLimit = 0)),
                expectedConfirmationText = "EVENT",
            )
            store.save(listOf(item, item))
        } finally {
            dir.deleteRecursively()
        }
    }
}
