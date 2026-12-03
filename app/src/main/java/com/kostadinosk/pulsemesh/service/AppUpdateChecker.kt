// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ApkVariantAsset(
    val flavor: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long = 0L,
    val sha256Url: String = "",
    val expectedSha256Hex: String = ""
) {
    fun sizeLabel(defaultApprox: String): String {
        if (sizeBytes <= 0L) return defaultApprox
        val mb = sizeBytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 10.0) String.format(java.util.Locale.US, "%.0f MB", mb)
        else String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val releaseTitle: String,
    val releaseNotesSnippet: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String,
    val apkFileName: String = "",
    val sha256Url: String = "",
    val expectedSha256Hex: String = "",
    val flavorMatched: String = "",
    val liteAsset: ApkVariantAsset? = null,
    val fullAsset: ApkVariantAsset? = null
) {
    fun forFlavor(preferredFlavor: String): AppUpdateInfo {
        val norm = preferredFlavor.trim().lowercase()
        val chosen = when (norm) {
            "full" -> fullAsset ?: liteAsset
            "lite" -> liteAsset ?: fullAsset
            else -> null
        } ?: return this
        return copy(
            apkDownloadUrl = chosen.downloadUrl,
            apkFileName = chosen.fileName,
            sha256Url = chosen.sha256Url,
            expectedSha256Hex = chosen.expectedSha256Hex,
            flavorMatched = chosen.flavor
        )
    }
}

/**
 * Lightweight, privacy-respecting GitHub Releases startup update checker for PulseMesh.
 *
 * Strictly skipped when Off-Grid Mode is active (`isInternetEnabled == false`).
 * Queries `https://api.github.com/repos/Kostadinosk/PulseMesh/releases/latest` once on startup
 * (or on manual button tap) and compares semantic version numbers (`major.minor.patch`).
 */
object AppUpdateChecker {

    const val DEFAULT_UPDATE_FEED_URL = "https://api.github.com/repos/Kostadinosk/PulseMesh/releases/latest"
    private const val RELEASES_FALLBACK_URL = "https://github.com/Kostadinosk/PulseMesh/releases/latest"

    /**
     * Resolves the effective update feed URL. Accepts any HTTPS URL (or loopback HTTP for tests)
     * serving the standard GitHub Releases JSON + `.sha256` sidecar format.
     */
    fun resolveUpdateFeedUrl(customFeedUrl: String?): String {
        val clean = customFeedUrl?.trim().orEmpty()
        if (clean.isEmpty()) return DEFAULT_UPDATE_FEED_URL
        return if (clean.startsWith("https://") || clean.startsWith("http://127.0.0.1") || clean.startsWith("http://localhost")) {
            clean
        } else {
            DEFAULT_UPDATE_FEED_URL
        }
    }

    /**
     * Pure semantic version comparison (`isNewerVersion("v1.4.1", "1.4.0") == true`).
     */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val rParts = parseSemVer(remoteTag)
        val cParts = parseSemVer(currentVersion)
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parseSemVer(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }

    suspend fun checkForUpdate(
        currentVersion: String,
        flavorTier: String = com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER,
        customFeedUrl: String? = null
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        if (!com.kostadinosk.pulsemesh.BuildConfig.SELF_UPDATER_ENABLED) {
            return@withContext Result.success(null)
        }
        runCatching {
            val feedUrl = resolveUpdateFeedUrl(customFeedUrl)
            val conn = com.kostadinosk.pulsemesh.util.NetworkGuard.openHttp(URL(feedUrl)).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("Accept", "application/vnd.github+json, application/json")
                setRequestProperty("User-Agent", "PulseMesh-Android/$currentVersion")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub API HTTP $code")
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseReleaseJson(body, currentVersion, flavorTier)
            } finally {
                runCatching { conn.disconnect() }
            }
        }
    }

    internal fun parseReleaseJson(
        jsonBody: String,
        currentVersion: String,
        flavorTier: String = com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER
    ): AppUpdateInfo? {
        val obj = JSONObject(jsonBody)
        val tag = obj.optString("tag_name").trim()
        if (tag.isBlank() || !isNewerVersion(tag, currentVersion)) return null

        val htmlUrl = obj.optString("html_url").ifBlank { RELEASES_FALLBACK_URL }
        val title = obj.optString("name").ifBlank { "PulseMesh $tag" }
        val rawNotes = obj.optString("body").trim()
        val snippet = rawNotes
            .lineSequence()
            .map { it.trim().removePrefix("#").removePrefix("-").removePrefix("*").trim() }
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString(" • ")
            .take(180)

        val flavorNorm = flavorTier.trim().lowercase().ifBlank { "lite" }
        var apkUrl = htmlUrl
        var apkFileName = ""
        var bestApkRank = Int.MAX_VALUE

        val shaCandidates = mutableListOf<Pair<String, String>>() // lowerName -> url
        data class RawApkEntry(val origName: String, val lowerName: String, val dl: String, val sizeBytes: Long)
        val rawApkEntries = mutableListOf<RawApkEntry>()
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val origName = a.optString("name").trim()
                val lowerName = origName.lowercase()
                val dl = a.optString("browser_download_url").trim()
                val sizeBytes = a.optLong("size", 0L)
                if (dl.isBlank()) continue

                if (lowerName.endsWith(".apk") && !lowerName.contains("debug")) {
                    rawApkEntries.add(RawApkEntry(origName, lowerName, dl, sizeBytes))
                    val rank = when {
                        lowerName.contains(flavorNorm) -> 0
                        lowerName == "app-release.apk" -> 1
                        else -> 2
                    }
                    if (rank < bestApkRank) {
                        bestApkRank = rank
                        apkUrl = dl
                        apkFileName = origName
                    }
                } else if (
                    lowerName.endsWith(".sha256") ||
                    lowerName == "sha256sums.txt" ||
                    lowerName == "checksums.txt" ||
                    lowerName == "sha256sums"
                ) {
                    shaCandidates.add(Pair(lowerName, dl))
                }
            }
        }

        fun resolveShaUrlFor(targetFileName: String, targetFlavor: String): String {
            val targetLower = targetFileName.lowercase()
            return shaCandidates.firstOrNull { (n, _) ->
                targetLower.isNotBlank() && n == "$targetLower.sha256"
            }?.second
                ?: shaCandidates.firstOrNull { (n, _) ->
                    targetFlavor.isNotBlank() && n.endsWith(".sha256") && n.contains(targetFlavor)
                }?.second
                ?: shaCandidates.firstOrNull { (n, _) ->
                    n == "sha256sums.txt" || n == "checksums.txt" || n == "sha256sums"
                }?.second
                ?: shaCandidates.firstOrNull { (n, _) ->
                    n.endsWith(".sha256") && !n.contains("debug")
                }?.second
                ?: ""
        }

        fun resolveInlineShaFor(targetFileName: String): String {
            if (targetFileName.isBlank()) return ""
            return VerifiedApkUpdater.parseExpectedSha256ForAsset(
                checksumText = rawNotes,
                assetFileName = targetFileName,
                requireFilenameMatch = true
            ).orEmpty()
        }

        val liteRaw = rawApkEntries.firstOrNull { it.lowerName.contains("lite") }
        val fullRaw = rawApkEntries.firstOrNull { it.lowerName.contains("full") }

        val liteVariant = liteRaw?.let {
            ApkVariantAsset(
                flavor = "lite",
                fileName = it.origName,
                downloadUrl = it.dl,
                sizeBytes = it.sizeBytes,
                sha256Url = resolveShaUrlFor(it.origName, "lite"),
                expectedSha256Hex = resolveInlineShaFor(it.origName)
            )
        }
        val fullVariant = fullRaw?.let {
            ApkVariantAsset(
                flavor = "full",
                fileName = it.origName,
                downloadUrl = it.dl,
                sizeBytes = it.sizeBytes,
                sha256Url = resolveShaUrlFor(it.origName, "full"),
                expectedSha256Hex = resolveInlineShaFor(it.origName)
            )
        }

        val sha256Url = resolveShaUrlFor(apkFileName, flavorNorm)
        val inlineSha = resolveInlineShaFor(apkFileName)

        return AppUpdateInfo(
            currentVersion = currentVersion,
            latestVersion = tag.removePrefix("v").removePrefix("V"),
            releaseTitle = title,
            releaseNotesSnippet = snippet,
            apkDownloadUrl = apkUrl,
            releasePageUrl = htmlUrl,
            apkFileName = apkFileName,
            sha256Url = sha256Url,
            expectedSha256Hex = inlineSha,
            flavorMatched = if (bestApkRank == 0) flavorNorm else "",
            liteAsset = liteVariant,
            fullAsset = fullVariant
        )
    }
}
