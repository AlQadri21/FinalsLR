package com.finals.lr.data.vault

import java.security.MessageDigest

object Sha256Hasher {
    fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
}
