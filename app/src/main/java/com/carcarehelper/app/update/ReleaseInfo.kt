package com.carcarehelper.app.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One parsed `CarCareHelper-<versionName>-<versionCode>.apk` asset name. */
data class ReleaseAssetName(
    val versionName: String,
    val versionCode: Long,
)

/**
 * The release the updater would install: the tag, the version it carries and
 * where the APK asset lives, plus the SHA-256 the release body must publish
 * and the human-readable notes. [sha256] is null only when the release body
 * does not contain a `sha256:` line — the downloader then fails closed (a
 * release without a published checksum is never installed).
 */
data class ReleaseInfo(
    val tag: String,
    val versionCode: Long,
    val versionName: String,
    val apkAssetUrl: String,
    val apkAssetName: String,
    val sha256: String?,
    val notes: String?,
)

/**
 * Pure parsing of the GitHub `releases/latest` JSON, in the tolerant
 * kotlinx-serialization tree-navigation style of MyCarJsonParser (no codegen
 * plugin, no Android org.json). Everything here is side-effect free so it is
 * testable with plain JUnit; GitHubReleaseClient applies it to the HTTP body.
 */
object ReleaseInfoParser {
    // Asset naming convention this updater publishes and consumes; the
    // versionCode is the last dash-separated number before `.apk`.
    private val ASSET_NAME_REGEX = Regex("^CarCareHelper-(.+)-(\\d+)\\.apk$")

    // One line of the release body: `sha256: <64 hex>` (case-insensitive key
    // and digits, lowercase output). Shared with [ReleaseNotes] — the same
    // line is stripped from user-facing rendering.
    internal val SHA256_LINE_REGEX = Regex("(?im)^sha256:\\s*([0-9a-f]{64})\\s*$")

    private const val KEY_TAG_NAME = "tag_name"
    private const val KEY_BODY = "body"
    private const val KEY_ASSETS = "assets"
    private const val KEY_ASSET_NAME = "name"
    private const val KEY_ASSET_URL = "browser_download_url"

    /**
     * Parses the `releases/latest` JSON and picks the APK asset that follows
     * the naming convention. Returns null when the payload is not an object,
     * has no tag or carries no matching APK asset (nothing installable).
     */
    fun parseLatestRelease(text: String): ReleaseInfo? {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        val tag = root?.stringOrNull(KEY_TAG_NAME)
        val asset = root?.let(::firstApkAsset)
        val body = root?.stringOrNull(KEY_BODY)
        if (tag == null || asset == null) return null
        return ReleaseInfo(
            tag = tag,
            versionCode = asset.parsedName.versionCode,
            versionName = asset.parsedName.versionName,
            apkAssetUrl = asset.url,
            apkAssetName = asset.name,
            sha256 = sha256FromBody(body),
            notes = body?.trim(),
        )
    }

    /**
     * `CarCareHelper-0.2.0-2.apk` → (versionName "0.2.0", versionCode 2).
     * Malformed names (wrong prefix, no trailing versionCode, not an APK) →
     * null; a versionName may itself contain dashes as long as the name ends
     * in `-<digits>.apk`.
     */
    fun parseAssetName(name: String): ReleaseAssetName? = ASSET_NAME_REGEX.matchEntire(name)?.let(::parsedAssetName)

    private fun parsedAssetName(match: MatchResult): ReleaseAssetName? {
        val versionCode = match.groupValues[2].toLongOrNull() ?: return null
        return ReleaseAssetName(versionName = match.groupValues[1], versionCode = versionCode)
    }

    /**
     * Extracts the `sha256: <64 hex>` line from a release body; null when the
     * body is null or the line is missing/malformed (shorter or longer hex).
     */
    fun sha256FromBody(body: String?): String? = body?.let { SHA256_LINE_REGEX.find(it)?.groupValues[1] }

    /** First asset following the naming convention, with its download URL. */
    private fun firstApkAsset(root: JsonObject): SelectedAsset? {
        val assets = root[KEY_ASSETS] as? JsonArray ?: return null
        return assets.mapNotNull(::selectedAsset).firstOrNull()
    }

    /** One assets[] element → installable asset; non-conforming elements → null. */
    private fun selectedAsset(element: JsonElement): SelectedAsset? {
        val asset = element as? JsonObject
        val name = asset?.stringOrNull(KEY_ASSET_NAME)
        val parsedName = name?.let(::parseAssetName)
        val url = asset?.stringOrNull(KEY_ASSET_URL)
        return when {
            name == null || parsedName == null || url == null -> null
            else -> SelectedAsset(name = name, url = url, parsedName = parsedName)
        }
    }

    private data class SelectedAsset(
        val name: String,
        val url: String,
        val parsedName: ReleaseAssetName,
    )

    /** org.json-style `optString` tolerance: JsonNull / missing key → null. */
    private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
}
