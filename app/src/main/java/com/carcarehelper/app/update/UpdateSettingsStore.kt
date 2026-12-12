package com.carcarehelper.app.update

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * The release a startup check found and persisted for the Settings card.
 * Everything [UpdateController] needs to re-offer the update (and redownload
 * it) after process death; [notes] ride along (the RAW release body — user
 * facing rendering strips the checksum line) so a restored card still shows
 * the release notes.
 */
data class PendingRelease(
    val tag: String,
    val versionCode: Long,
    val versionName: String,
    val apkAssetUrl: String,
    val sha256: String?,
    val notes: String? = null,
)

/**
 * Offline changelog cache: the notes of the release the updater last fetched,
 * keyed by its versionName. Written at check time — for a NEWER release at
 * Found time, and for the INSTALLED release when a check reports up to date
 * (that is the only path that ever gives sideloaded installs their own
 * version's notes). Read on the first launch after the APK update installs —
 * so the «What's new» dialog works offline with no extra network calls. It
 * survives the update because SharedPreferences persist across it; it lives
 * under its own key so the stale-pending cleanup never discards it.
 */
data class CachedChangelog(
    val versionName: String,
    val notes: String,
)

/** Update cadence + availability policy; pure JVM (see BackupPolicy). */
object UpdatePolicy {
    /** Silent startup checks run at most once per day. */
    const val CHECK_INTERVAL_MILLIS: Long = 24L * 60L * 60L * 1000L

    /**
     * True when a silent check may run now: never checked before, or the last
     * check is at least [CHECK_INTERVAL_MILLIS] old.
     */
    fun isCheckDue(
        lastCheckEpochMillis: Long?,
        nowEpochMillis: Long,
    ): Boolean =
        lastCheckEpochMillis == null ||
            nowEpochMillis - lastCheckEpochMillis >= CHECK_INTERVAL_MILLIS

    /**
     * True when a silent startup check may run now: the user opted into
     * automatic updates AND the once-a-day cadence gate ([isCheckDue]) says
     * due. (The placeholder-slug and Robolectric guards live at the call site
     * in [UpdateConfig.launchStartupCheckIfDue].)
     */
    fun isStartupCheckDue(
        autoUpdateEnabled: Boolean,
        lastCheckEpochMillis: Long?,
        nowEpochMillis: Long,
    ): Boolean = autoUpdateEnabled && isCheckDue(lastCheckEpochMillis, nowEpochMillis)

    /** True when the fetched release would upgrade the installed build. */
    fun isNewer(
        releaseVersionCode: Long,
        installedVersionCode: Long,
    ): Boolean = releaseVersionCode > installedVersionCode
}

/**
 * Settings of the self-updater: when the last (silent or manual) check ran,
 * the release it found, if any, and the opt-in switch for automatic checks.
 * An interface so tests and previews can swap the store.
 */
interface UpdateSettingsStore {
    /** When the last update check finished; null = never checked. */
    fun lastCheckEpochMillis(): Long?

    fun setLastCheckEpochMillis(epochMillis: Long)

    /** The release a previous check found, if it has not been superseded. */
    fun pendingRelease(): PendingRelease?

    /** Stores (or clears with null) the pending release. */
    fun setPendingRelease(release: PendingRelease?)

    /** The changelog cache written by the last check (newer release, or the installed one on up-to-date). */
    fun cachedChangelog(): CachedChangelog?

    /** Stores (or clears with null) the cached changelog. */
    fun setCachedChangelog(changelog: CachedChangelog?)

    /** The version whose changelog the «What's new» dialog already showed. */
    fun lastShownChangelogVersion(): String?

    /** Marks [versionName] shown so the dialog never repeats for it. */
    fun setLastShownChangelogVersion(versionName: String)

    /**
     * Whether the user opted into automatic (once-a-day, silent, on-start)
     * update checks; default false — automatic checks never run until this is
     * flipped in Settings. Flipping it off stops future startup checks
     * immediately (the next launch simply sees the flag).
     */
    fun autoUpdateEnabled(): Boolean

    /** Persists [autoUpdateEnabled]. */
    fun setAutoUpdateEnabled(enabled: Boolean)
}

// Pinned pref names (external tooling seeds/reads cached_changelog on an
// emulator) and JSON field keys — file level so the store class below stays a
// thin set of overrides and the JSON-tree helpers stay pure file functions.
private const val PREFS_NAME = "update_settings"
private const val KEY_LAST_CHECK = "last_check_epoch_millis"
private const val KEY_PENDING_RELEASE = "pending_release"
private const val KEY_AUTO_UPDATE = "auto_update_enabled"
private const val KEY_CACHED_CHANGELOG = "cached_changelog"
private const val KEY_LAST_SHOWN_CHANGELOG = "last_shown_changelog_version"
private const val DEFAULT_AUTO_UPDATE = false
private const val KEY_TAG = "tag"
private const val KEY_VERSION_CODE = "versionCode"
private const val KEY_VERSION_NAME = "versionName"
private const val KEY_ASSET_URL = "apkAssetUrl"
private const val KEY_SHA256 = "sha256"
private const val KEY_NOTES = "notes"

/** SharedPreferences-backed [UpdateSettingsStore]; survives process death. */
class SharedPrefsUpdateSettingsStore(
    context: Context,
) : UpdateSettingsStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun lastCheckEpochMillis(): Long? =
        if (prefs.contains(KEY_LAST_CHECK)) prefs.getLong(KEY_LAST_CHECK, 0L) else null

    override fun setLastCheckEpochMillis(epochMillis: Long) {
        prefs.edit { putLong(KEY_LAST_CHECK, epochMillis) }
    }

    override fun autoUpdateEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_UPDATE, DEFAULT_AUTO_UPDATE)

    override fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_UPDATE, enabled) }
    }

    override fun pendingRelease(): PendingRelease? =
        prefs.getString(KEY_PENDING_RELEASE, null)?.let { raw ->
            (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.let(::pendingFrom)
        }

    override fun setPendingRelease(release: PendingRelease?) {
        prefs.edit {
            if (release == null) remove(KEY_PENDING_RELEASE) else putString(KEY_PENDING_RELEASE, release.encode())
        }
    }

    override fun cachedChangelog(): CachedChangelog? =
        prefs.getString(KEY_CACHED_CHANGELOG, null)?.let { raw ->
            (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.let(::changelogFrom)
        }

    override fun setCachedChangelog(changelog: CachedChangelog?) {
        prefs.edit {
            if (changelog == null) {
                remove(KEY_CACHED_CHANGELOG)
            } else {
                putString(KEY_CACHED_CHANGELOG, changelog.encode())
            }
        }
    }

    override fun lastShownChangelogVersion(): String? = prefs.getString(KEY_LAST_SHOWN_CHANGELOG, null)

    override fun setLastShownChangelogVersion(versionName: String) {
        prefs.edit { putString(KEY_LAST_SHOWN_CHANGELOG, versionName) }
    }
}

/** kotlinx JSON tree (no codegen plugin) — robust field order and types. */
private fun PendingRelease.encode(): String =
    buildJsonObject {
        put(KEY_TAG, JsonPrimitive(tag))
        put(KEY_VERSION_CODE, JsonPrimitive(versionCode))
        put(KEY_VERSION_NAME, JsonPrimitive(versionName))
        put(KEY_ASSET_URL, JsonPrimitive(apkAssetUrl))
        put(KEY_SHA256, JsonPrimitive(sha256))
        put(KEY_NOTES, JsonPrimitive(notes))
    }.toString()

/**
 * Missing/extra required fields → null; the whole release is dropped, not
 * partially kept. [notes] is optional: a pending release persisted by an
 * older build (JSON without the field) decodes with notes = null.
 */
private fun pendingFrom(root: JsonObject): PendingRelease? {
    val tag = root.stringOrNull(KEY_TAG)
    val versionCode = (root[KEY_VERSION_CODE] as? JsonPrimitive)?.content?.toLongOrNull()
    val versionName = root.stringOrNull(KEY_VERSION_NAME)
    val assetUrl = root.stringOrNull(KEY_ASSET_URL)
    val sha256 = root.stringOrNull(KEY_SHA256)
    val notes = root.stringOrNull(KEY_NOTES)
    return when {
        tag == null || versionCode == null || versionName == null -> null
        assetUrl == null -> null
        else -> PendingRelease(tag, versionCode, versionName, assetUrl, sha256, notes)
    }
}

private fun CachedChangelog.encode(): String =
    buildJsonObject {
        put(KEY_VERSION_NAME, JsonPrimitive(versionName))
        put(KEY_NOTES, JsonPrimitive(notes))
    }.toString()

private fun changelogFrom(root: JsonObject): CachedChangelog? {
    val versionName = root.stringOrNull(KEY_VERSION_NAME)
    val notes = root.stringOrNull(KEY_NOTES)
    return when {
        versionName == null || notes == null -> null
        else -> CachedChangelog(versionName, notes)
    }
}

/** org.json-style `optString` tolerance: JsonNull / missing key → null. */
private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** What the store persists for a found release (notes ride along for the card). */
internal fun ReleaseInfo.toPendingRelease(): PendingRelease =
    PendingRelease(
        tag = tag,
        versionCode = versionCode,
        versionName = versionName,
        apkAssetUrl = apkAssetUrl,
        sha256 = sha256,
        notes = notes,
    )

/** Rebuilds a card-offerable release; the asset name rides in the URL. */
internal fun PendingRelease.toReleaseInfo(): ReleaseInfo =
    ReleaseInfo(
        tag = tag,
        versionCode = versionCode,
        versionName = versionName,
        apkAssetUrl = apkAssetUrl,
        apkAssetName = apkAssetUrl.substringAfterLast('/'),
        sha256 = sha256,
        notes = notes,
    )
