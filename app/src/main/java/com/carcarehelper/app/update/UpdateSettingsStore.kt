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
 * it) after process death; notes are not persisted — they live on the card
 * only while the release was just fetched.
 */
data class PendingRelease(
    val tag: String,
    val versionCode: Long,
    val versionName: String,
    val apkAssetUrl: String,
    val sha256: String?,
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

    /** kotlinx JSON tree (no codegen plugin) — robust field order and types. */
    private fun PendingRelease.encode(): String =
        buildJsonObject {
            put(KEY_TAG, JsonPrimitive(tag))
            put(KEY_VERSION_CODE, JsonPrimitive(versionCode))
            put(KEY_VERSION_NAME, JsonPrimitive(versionName))
            put(KEY_ASSET_URL, JsonPrimitive(apkAssetUrl))
            put(KEY_SHA256, JsonPrimitive(sha256))
        }.toString()

    /** Missing/extra fields → null; the whole release is dropped, not partially kept. */
    private fun pendingFrom(root: JsonObject): PendingRelease? {
        val tag = root.stringOrNull(KEY_TAG)
        val versionCode = (root[KEY_VERSION_CODE] as? JsonPrimitive)?.content?.toLongOrNull()
        val versionName = root.stringOrNull(KEY_VERSION_NAME)
        val assetUrl = root.stringOrNull(KEY_ASSET_URL)
        val sha256 = root.stringOrNull(KEY_SHA256)
        return when {
            tag == null || versionCode == null || versionName == null -> null
            assetUrl == null -> null
            else -> PendingRelease(tag, versionCode, versionName, assetUrl, sha256)
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val PREFS_NAME = "update_settings"
        const val KEY_LAST_CHECK = "last_check_epoch_millis"
        const val KEY_PENDING_RELEASE = "pending_release"
        const val KEY_AUTO_UPDATE = "auto_update_enabled"
        const val DEFAULT_AUTO_UPDATE = false
        const val KEY_TAG = "tag"
        const val KEY_VERSION_CODE = "versionCode"
        const val KEY_VERSION_NAME = "versionName"
        const val KEY_ASSET_URL = "apkAssetUrl"
        const val KEY_SHA256 = "sha256"
    }
}

/** What the store persists for a found release (notes are dropped). */
internal fun ReleaseInfo.toPendingRelease(): PendingRelease =
    PendingRelease(
        tag = tag,
        versionCode = versionCode,
        versionName = versionName,
        apkAssetUrl = apkAssetUrl,
        sha256 = sha256,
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
        notes = null,
    )
