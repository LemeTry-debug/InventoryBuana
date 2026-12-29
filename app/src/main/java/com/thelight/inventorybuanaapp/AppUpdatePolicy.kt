package com.thelight.inventorybuanaapp

import java.net.URI
import java.net.URISyntaxException

internal object AppUpdatePolicy {
    fun isUpdateAvailable(installedVersionCode: Long, latestVersionCode: Long): Boolean =
        latestVersionCode > installedVersionCode

    fun isValidApkUrl(value: String): Boolean =
        try {
            val uri = URI(value)
            (uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank()) &&
                (uri.rawUserInfo == null)
        } catch (_: URISyntaxException) {
            false
        }

    fun isValidSha256(value: String): Boolean = value.matches(Regex("[a-fA-F0-9]{64}"))
}
