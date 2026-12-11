package com.carcarehelper.app.backup

import com.carcarehelper.app.data.export.BackupZipFormat
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** Summary of a validated backup zip — the payload of the confirm dialog. */
data class RestorePlan(
    val createdAtEpochMillis: Long,
    /**
     * Data rows (header excluded) per top-level CSV entry. An approximation:
     * multiline quoted fields would count extra lines, which is fine for a
     * "what is inside this backup" preview.
     */
    val csvRowCounts: Map<String, Int>,
    val attachmentCount: Int,
) {
    /** Rows in `vehicles.csv` when present — feeds the "vehicles in backup" line. */
    val vehicleCount: Int? get() = csvRowCounts[VEHICLES_CSV]

    private companion object {
        const val VEHICLES_CSV = "vehicles.csv"
    }
}

/** Why a picked file is not a restorable CarCareHelper backup. */
enum class RestoreInvalidReason {
    /** The stream is not a readable zip archive at all. */
    NOT_A_ZIP,

    /** Some entry name would escape the extraction directory ("..", absolute paths). */
    UNSAFE_ENTRY,

    /** No manifest.json entry. */
    NO_MANIFEST,

    /** manifest.json exists but does not carry the expected fields. */
    BAD_MANIFEST,

    /** The manifest names a different app. */
    WRONG_APP,

    /** No `database/carcare.db` entry — nothing to restore from. */
    NO_DATABASE,
}

/** Outcome of [BackupRestorer.validate]. */
sealed interface RestoreValidation {
    data class Valid(
        val plan: RestorePlan,
    ) : RestoreValidation

    data class Invalid(
        val reason: RestoreInvalidReason,
    ) : RestoreValidation
}

/**
 * The database and attachments extracted from a backup zip into the cache
 * staging directory, ready for [BackupRestorer.performRestore].
 */
class StagedRestore(
    val root: File,
    val database: File,
    val attachments: File?,
    val plan: RestorePlan,
) {
    /** Deletes the staging directory; safe to call more than once. */
    fun cleanup() {
        root.deleteRecursively()
    }
}

/** A failed staging or restore swap; [message] is shown to the user. */
class RestoreException(
    message: String,
) : Exception(message)

/**
 * Restores a backup zip written by [BackupManager] (the §10/§10a export
 * format) with REPLACE-ALL semantics — merging would duplicate rows when
 * moving to a new phone, so restore replaces the whole database and every
 * attachment. Flow: [validate] the picked zip (read-only), [stage] db +
 * attachments into a cache directory (still no live data touched), then
 * [performRestore] checkpoints+closes the live Room instance, copies the
 * staged attachments back and swaps the db file in atomically LAST; the UI
 * then restarts the process so no stale Room/DAO holder survives.
 *
 * Security note: the zip is picked by the user from their own storage — the
 * same trust level as the legacy CSV import — so the embedded database is
 * trusted user data, not hostile input. The only hardening applied is
 * path-traversal rejection: a corrupted archive must never write outside the
 * staging directory.
 *
 * Restoring does not touch the backup settings store, so the on-start auto
 * backup of the NEXT launch simply captures the restored data.
 */
interface BackupRestorer {
    /**
     * Opens the user-picked backup for reading; null when the provider refuses
     * or the stream dies mid-copy. The provider stream is consumed exactly
     * ONCE — copied whole into a cache spill file (cloud providers such as
     * Google Drive serve every open as a fresh one-shot download stream) — and
     * the returned stream reads that local copy, so a later [stage] of the
     * same uri never asks the provider for the document again.
     */
    fun openBackup(uri: String): InputStream?

    /**
     * Read-only pre-check: manifest parses, names this app and the database
     * entry exists; entry names are traversal-guarded. Consumes [zip].
     */
    fun validate(zip: InputStream): RestoreValidation

    /**
     * Extracts `database/carcare.db` and the `attachments` entries into the
     * cache staging directory. Reuses the spill file [openBackup] captured for
     * [uri] (or captures one itself when called directly). Throws
     * [RestoreException] on anything invalid (including traversal attempts) —
     * on failure nothing is left on disk.
     */
    fun stage(uri: String): StagedRestore

    /**
     * Applies the staged data: checkpoint+close the live database, copy the
     * staged attachments over the current ones, then replace the live db file
     * (removing stale `-wal`/`-shm` sidecars) atomically. Throws on failure;
     * the live database is only mutated after everything else succeeded.
     */
    fun performRestore(staged: StagedRestore)
}

/**
 * Pure-JVM [BackupRestorer] over `java.util.zip`: every path and the live-db
 * close hook are injected, so the whole class tests with plain JUnit + temp
 * dirs (no Robolectric). The AppContainer wires it to `cacheDir`, the content
 * resolver and its own terminal `closeDatabase()` hook.
 *
 * Google Drive's documents provider serves every `openInputStream` as a fresh
 * one-shot, non-seekable download stream, and re-opening the same document
 * regularly fails — the original validate-then-stage flow consumed the stream
 * twice and the second download made the restore fail. The provider stream is
 * now read exactly once, spilled whole into [BackupSpillCache], and every zip
 * pass (validate, stage) reads that local file.
 */
class ZipBackupRestorer(
    private val stagingRoot: File,
    private val openZip: (uri: String) -> InputStream?,
    private val liveDatabaseFile: () -> File,
    private val liveFilesDir: () -> File,
    private val checkpointAndClose: () -> Unit,
) : BackupRestorer {
    private val spill = BackupSpillCache(File(stagingRoot.parentFile, stagingRoot.name + SPILL_SUFFIX))

    override fun openBackup(uri: String): InputStream? {
        spill.discard()
        val input = openZip(uri) ?: return null
        return spill.capture(uri, input)?.inputStream()
    }

    override fun validate(zip: InputStream): RestoreValidation =
        try {
            val scan = scanBackup(zip) { _, _ -> }
            val manifest = scan.manifestText?.let(::parseManifest)
            when {
                // ZipInputStream reports a non-zip stream as "no entries" rather
                // than throwing, so an entry-less scan is the not-a-zip case.
                !scan.sawAnyEntry -> RestoreValidation.Invalid(RestoreInvalidReason.NOT_A_ZIP)
                scan.manifestText == null -> RestoreValidation.Invalid(RestoreInvalidReason.NO_MANIFEST)
                manifest == null -> RestoreValidation.Invalid(RestoreInvalidReason.BAD_MANIFEST)
                manifest.app != BackupZipFormat.APP_NAME -> RestoreValidation.Invalid(RestoreInvalidReason.WRONG_APP)
                !scan.hasDatabase -> RestoreValidation.Invalid(RestoreInvalidReason.NO_DATABASE)
                else ->
                    RestoreValidation.Valid(
                        RestorePlan(manifest.createdAtEpochMillis, scan.csvRowCounts, scan.attachmentCount),
                    )
            }
        } catch (_: RestoreException) {
            // The scanner only throws this for unsafe (traversal) entry names.
            RestoreValidation.Invalid(RestoreInvalidReason.UNSAFE_ENTRY)
        } catch (_: Exception) {
            RestoreValidation.Invalid(RestoreInvalidReason.NOT_A_ZIP)
        }

    override fun stage(uri: String): StagedRestore {
        stagingRoot.deleteRecursively()
        if (!stagingRoot.mkdirs()) throw RestoreException("Cannot create the restore staging directory")
        return try {
            val archive = spillOf(uri)
            val databaseTarget = File(stagingRoot, DATABASE_FILE_NAME)
            val attachmentsTarget = File(stagingRoot, ATTACHMENTS_DIR)
            val scan =
                scanBackup(archive.inputStream()) { entry, zip ->
                    when (entry.name) {
                        BackupZipFormat.DATABASE_ENTRY -> extractFile(zip, databaseTarget)
                        else -> {
                            val relative = entry.name.removePrefix(BackupZipFormat.ATTACHMENTS_PREFIX)
                            extractFile(zip, File(attachmentsTarget, relative))
                        }
                    }
                }
            val manifest =
                scan.manifestText
                    ?.let(::parseManifest)
                    ?: throw RestoreException("Backup has no readable manifest")
            if (manifest.app != BackupZipFormat.APP_NAME) throw RestoreException("Backup was made by another app")
            if (!databaseTarget.isFile) throw RestoreException("Backup contains no database")
            // The staged db + attachments are extracted; the archive itself
            // is no longer needed and leaves the cache with the staging.
            spill.discard()
            StagedRestore(
                stagingRoot,
                databaseTarget,
                attachmentsTarget.takeIf { it.isDirectory },
                RestorePlan(manifest.createdAtEpochMillis, scan.csvRowCounts, scan.attachmentCount),
            )
        } catch (exception: RestoreException) {
            stagingRoot.deleteRecursively()
            spill.discard()
            throw exception
        } catch (ignored: Exception) {
            // "ignored" is detekt's sanctioned name: the cause is not rethrown
            // as-is, its message travels on inside the RestoreException.
            stagingRoot.deleteRecursively()
            spill.discard()
            throw RestoreException(ignored.message ?: ignored.javaClass.simpleName)
        }
    }

    /**
     * The local archive [stage] reads: the spill [openBackup] captured for
     * [uri] when there is one, else a fresh single-open capture from the
     * provider (direct stage callers such as tests never opened the uri).
     */
    private fun spillOf(uri: String): File {
        spill.fileFor(uri)?.let { return it }
        val input = openZip(uri) ?: throw RestoreException("Cannot open the selected backup")
        return spill.capture(uri, input) ?: throw RestoreException("Reading the backup failed")
    }

    override fun performRestore(staged: StagedRestore) {
        if (!staged.database.isFile) throw RestoreException("Staged database is missing")
        try {
            checkpointAndClose()
            copyAttachments(staged.attachments)
            // The db swap comes LAST: every step above can still fail without
            // the live database having been touched.
            replaceDatabase(staged.database)
        } finally {
            runCatching { staged.cleanup() }
        }
    }

    /** What one pass over the zip learned about its entries. */
    private class BackupScan {
        var sawAnyEntry: Boolean = false
        var manifestText: String? = null
        var hasDatabase: Boolean = false
        var attachmentCount: Int = 0
        val csvRowCounts = mutableMapOf<String, Int>()
    }

    /**
     * Streams the whole archive once, classifying entries into [BackupScan];
     * [extract] is invoked for the database and attachment entries so stage()
     * can write them while validate() passes a no-op. Throws on unreadable
     * input or unsafe entry names (traversal guard).
     */
    private fun scanBackup(
        input: InputStream,
        extract: (ZipEntry, ZipInputStream) -> Unit,
    ): BackupScan {
        val scan = BackupScan()
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                classifyEntry(entry, zip, scan, extract)
                entry = zip.nextEntry
            }
        }
        return scan
    }

    private fun classifyEntry(
        entry: ZipEntry,
        zip: ZipInputStream,
        scan: BackupScan,
        extract: (ZipEntry, ZipInputStream) -> Unit,
    ) {
        val name = entry.name
        if (!isSafeEntryName(name)) throw RestoreException("Unsafe entry in backup: $name")
        scan.sawAnyEntry = true
        when {
            entry.isDirectory -> Unit
            name == BackupZipFormat.MANIFEST_ENTRY -> scan.manifestText = zip.readBytes().decodeToString()
            name == BackupZipFormat.DATABASE_ENTRY -> {
                scan.hasDatabase = true
                extract(entry, zip)
            }
            name.startsWith(BackupZipFormat.ATTACHMENTS_PREFIX) -> {
                scan.attachmentCount++
                if (name.length > BackupZipFormat.ATTACHMENTS_PREFIX.length) extract(entry, zip)
            }
            name.endsWith(CSV_SUFFIX) && !name.contains('/') -> {
                val rows =
                    zip
                        .readBytes()
                        .decodeToString()
                        .lineSequence()
                        .count { it.isNotBlank() }
                scan.csvRowCounts[name] = (rows - 1).coerceAtLeast(0)
            }
            // Other entries need no action: the CSVs' content already lives
            // inside the database this restore swaps in.
        }
    }

    /** Overwrite-by-name: staged attachment paths mirror the zip's filesDir-relative paths. */
    private fun copyAttachments(stagedAttachments: File?) {
        if (stagedAttachments == null) return
        val targetRoot = File(liveFilesDir(), ATTACHMENTS_DIR)
        stagedAttachments
            .walkTopDown()
            .filter { it.isFile }
            .forEach { source ->
                val target = File(targetRoot, source.relativeTo(stagedAttachments).path)
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
            }
    }

    private fun replaceDatabase(stagedDatabase: File) {
        val live = liveDatabaseFile()
        live.parentFile?.mkdirs()
        // Copy beside the target first: renameTo within one directory is
        // atomic, making the swap itself all-or-nothing.
        val temporary = File(live.parentFile, live.name + TEMP_SUFFIX)
        stagedDatabase.inputStream().use { input -> temporary.outputStream().use(input::copyTo) }
        // Sidecars of the OLD database must not survive next to the new file —
        // SQLite would try to replay them onto a mismatched db.
        for (suffix in DATABASE_SIDECAR_SUFFIXES) {
            File(live.parentFile, live.name + suffix).delete()
        }
        if (!temporary.renameTo(live)) {
            live.delete()
            if (!temporary.renameTo(live)) {
                temporary.copyTo(live, overwrite = true)
                temporary.delete()
            }
        }
    }

    private data class ParsedManifest(
        val app: String,
        val createdAtEpochMillis: Long,
    )

    /**
     * Minimal reader for the fixed manifest shape [ZipBackupWriter] emits
     * (`{"app":"...","schemaVersion":1,"createdAtEpochMillis":123,...}`). No
     * JSON dependency on purpose: the app stays free of a parser for one
     * hand-written object; null when either field is missing/unreadable.
     */
    private fun parseManifest(text: String): ParsedManifest? {
        val app =
            APP_IN_MANIFEST
                .matcher(text)
                .let { if (it.find()) it.group(1) else null }
        val createdAt =
            CREATED_AT_IN_MANIFEST
                .matcher(text)
                .let { if (it.find()) it.group(1)?.toLongOrNull() else null }
        return if (app == null || createdAt == null) null else ParsedManifest(app, createdAt)
    }

    private companion object {
        const val CSV_SUFFIX = ".csv"
        const val DATABASE_FILE_NAME = "carcare.db"
        const val ATTACHMENTS_DIR = "attachments"
        const val TEMP_SUFFIX = ".restore-tmp"
        const val SPILL_SUFFIX = ".incoming.zip"
        val DATABASE_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
        val APP_IN_MANIFEST: Pattern = Pattern.compile("\"app\"\\s*:\\s*\"([^\"]*)\"")
        val CREATED_AT_IN_MANIFEST: Pattern = Pattern.compile("\"createdAtEpochMillis\"\\s*:\\s*(-?\\d+)")
    }
}

/**
 * The spilled local copy of the picked backup archive, next to the staging
 * directory. Cloud documents providers (Google Drive) hand out a one-shot,
 * non-seekable download stream per open, so the archive is fetched once with
 * a plain buffered copy (no available()/mark/reset anywhere) and every zip
 * pass afterwards reads [file] instead of the provider.
 */
private class BackupSpillCache(
    private val file: File,
) {
    private var capturedForUri: String? = null

    /**
     * Copies [input] whole into the spill file and closes it; the captured
     * file, or null when the provider stream died mid-copy (a Drive download
     * abort) — nothing usable is kept in that case.
     */
    fun capture(
        uri: String,
        input: InputStream,
    ): File? =
        try {
            file.outputStream().use { output -> input.use { source -> source.copyTo(output) } }
            capturedForUri = uri
            file
        } catch (ignored: Exception) {
            discard()
            null
        }

    /** The spill captured for [uri], when its file survived on disk. */
    fun fileFor(uri: String): File? = file.takeIf { capturedForUri == uri && it.isFile }

    /** Forgets and deletes the spill; safe to call repeatedly. */
    fun discard() {
        capturedForUri = null
        file.delete()
    }
}

/** Writes the current zip entry to [target], creating parent directories. */
private fun extractFile(
    zip: ZipInputStream,
    target: File,
) {
    target.parentFile?.mkdirs()
    target.outputStream().use(zip::copyTo)
}

/**
 * Rejects entry names that would escape the extraction directory: absolute
 * paths (POSIX or Windows) and any `..` path segment.
 */
private fun isSafeEntryName(name: String): Boolean =
    name.isNotBlank() &&
        !name.startsWith("/") &&
        !name.contains('\\') &&
        !File(name).isAbsolute &&
        name.split('/').none { it == ".." }
