package com.finals.lr.automation.template

import com.finals.lr.domain.model.ScreenPoint

data class TemplateAction(
    val id: String,
    val templateId: String,
    val tapOffset: ScreenPoint,
    val minConfidence: Float = DEFAULT_MATCH_CONFIDENCE,
    val timeoutMs: Long,
    val retryLimit: Int,
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid template action id" }
        require(ID_PATTERN.matches(templateId)) { "Invalid template id" }
        require(minConfidence.isFinite() && minConfidence in 0f..1f) {
            "Minimum confidence must be between 0 and 1"
        }
        require(timeoutMs > 0L) { "Timeout must be positive" }
        require(retryLimit >= 0) { "Retry limit cannot be negative" }
    }

    fun authorizesTap(result: MatchResult): Boolean =
        result.found && result.bounds != null && result.confidence >= minConfidence

    fun tapPoint(result: MatchResult): ScreenPoint? {
        if (!authorizesTap(result)) return null
        val bounds = requireNotNull(result.bounds)
        return ScreenPoint(
            x = bounds.centerX() + tapOffset.x,
            y = bounds.centerY() + tapOffset.y,
        )
    }

    private companion object {
        val ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
    }
}
