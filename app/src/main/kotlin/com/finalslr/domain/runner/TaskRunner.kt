package com.finals.lr.domain.runner

import com.finals.lr.domain.model.ProfileId
import kotlinx.coroutines.flow.Flow

interface TaskRunner {
    fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent>
}
