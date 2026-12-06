package com.finals.lr.domain.model

class ProfileId(value: String) {
    val value: String = value.trim()

    init {
        require(ID_PATTERN.matches(this.value)) {
            "Profile ID must be 1-64 letters, digits, dots, underscores, or hyphens"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ProfileId && value == other.value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = value

    companion object {
        private val ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    }
}
