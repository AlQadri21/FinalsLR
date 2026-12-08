package com.finals.lr.update

import java.net.URI

object UpdateUrlValidator {
    private val IPV4_PATTERN = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun normalizeAndValidate(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        require(trimmed.isNotEmpty()) { "URL server update belum diisi" }
        val uri = try {
            URI(trimmed)
        } catch (error: Exception) {
            throw IllegalArgumentException("Format URL tidak valid", error)
        }
        val scheme = uri.scheme?.lowercase()
            ?: throw IllegalArgumentException("URL harus diawali https:// atau http://")
        require(uri.rawUserInfo == null) { "URL tidak boleh menyertakan username/password" }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "URL server tidak boleh memakai query atau fragment"
        }
        val host = uri.host?.lowercase()
            ?: throw IllegalArgumentException("Host URL server tidak valid")
        val cleanPath = uri.rawPath.orEmpty().trimEnd('/')
        require(!cleanPath.contains("..")) { "Path URL tidak valid" }

        when (scheme) {
            "https" -> Unit
            "http" -> require(isLocalOrPrivateLanHost(host)) {
                "HTTP tanpa TLS hanya diizinkan untuk localhost atau IP LAN privat (10.x / 172.16-31.x / 192.168.x); pakai HTTPS untuk domain publik"
            }
            else -> throw IllegalArgumentException("Skema URL harus https atau http")
        }

        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        return "$scheme://$host$portPart$cleanPath"
    }

    internal fun isLocalOrPrivateLanHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") {
            return true
        }
        val match = IPV4_PATTERN.matchEntire(host) ?: return false
        val octets = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }
}
