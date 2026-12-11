import Foundation
import Shared

/// Why a picked file is not a restorable CarCareHelper backup — the mirror
/// of Android's `RestoreInvalidReason` (backup/BackupRestorer.kt). All six
/// reasons surface to the user as ONE existing localized string
/// (backup_restore_result_invalid), exactly like Android, which shows the
/// same snackbar for every invalid reason.
enum RestoreInvalidReason: Equatable {
    /// The stream is not a readable zip archive at all.
    case notAZip
    /// Some entry name would escape the extraction directory ("..", absolute paths).
    case unsafeEntry
    /// No manifest.json entry.
    case noManifest
    /// manifest.json exists but does not carry the expected fields.
    case badManifest
    /// The manifest names a different app.
    case wrongApp
    /// No `database/carcare.db` entry — nothing to restore from.
    case noDatabase
}

/// Outcome of `BackupRestore.validate` — Android's `RestoreValidation`.
enum RestoreValidation: Equatable {
    case valid(RestorePlan)
    case invalid(RestoreInvalidReason)
}

/// Summary of a validated backup zip — the payload of the confirm dialog
/// (Android's `RestorePlan`). The per-CSV row counts are an approximation:
/// multiline quoted fields would count extra lines, fine for a preview.
struct RestorePlan: Equatable {
    let createdAtEpochMillis: Int64
    let csvRowCounts: [String: Int]
    let attachmentCount: Int

    /// Rows in `vehicles.csv` when present — feeds the "vehicles in backup" line.
    var vehicleCount: Int? {
        csvRowCounts[Self.vehiclesCsv]
    }

    private static let vehiclesCsv = "vehicles.csv"
}

/// A failed staging or restore swap; the message travels into the result
/// alert (Android's `RestoreException`).
struct RestoreException: LocalizedError {
    let message: String

    var errorDescription: String? {
        message
    }
}

/// The database and attachments extracted from a backup zip into the staging
/// directory, ready for `BackupRestore.perform` — Android's `StagedRestore`.
final class StagedRestore {
    let root: URL
    let database: URL
    let attachments: URL?
    let plan: RestorePlan

    init(
        root: URL,
        database: URL,
        attachments: URL?,
        plan: RestorePlan,
    ) {
        self.root = root
        self.database = database
        self.attachments = attachments
        self.plan = plan
    }

    /// Deletes the staging directory; safe to call more than once.
    func cleanup() {
        try? FileManager.default.removeItem(at: root)
    }
}

/**
 * The pure restore halves of the Android-parity zip backup (Android's
 * `BackupRestorer`/`ZipBackupRestorer`, ported to the `BackupExport`'s
 * file-level style): validate the picked archive read-only, stage db +
 * attachments into a temp directory (still no live data touched), and
 * perform the swap. The archive reader is the K/N `IosZipReader` — random
 * access, so validate and stage re-scan the same spilled bytes without
 * re-reading the picked file.
 *
 * REPLACE-ALL semantics, mirroring Android exactly — merging would duplicate
 * rows when moving to a new phone: `perform` copies the staged attachments
 * over the current ones and replaces the database file atomically LAST; the
 * caller (the view model) closes the live database BEFORE perform and
 * rebuilds the container after it, so the successor swap re-fills the app's
 * environment — the iOS replacement for Android's process restart
 * (`RestoreRestarter`); nothing restarts here, every screen re-resolves the
 * fresh database on next access.
 *
 * Security note: the zip is picked by the user from their own storage — the
 * same trust level as the legacy CSV import — so the embedded database is
 * trusted user data. The only hardening is path-traversal rejection: a
 * corrupted archive must never write outside the staging directory
 * (`IosZipReader.isSafeEntryName`, the exact Android guard).
 */
enum BackupRestore {
    // MARK: - Validate

    /// Read-only pre-check: manifest parses, names this app and the database
    /// entry exists; entry names are traversal-guarded. Never throws — every
    /// failure is a reason (Android's validate contract).
    static func validate(reader: IosZipReader) -> RestoreValidation {
        do {
            let scan = try scan(reader: reader)
            guard scan.sawAnyEntry else { return .invalid(.notAZip) }
            guard let manifestText = scan.manifestText else { return .invalid(.noManifest) }
            guard let manifest = parseManifest(manifestText) else { return .invalid(.badManifest) }
            guard manifest.app == BackupZipFormat.shared.APP_NAME else { return .invalid(.wrongApp) }
            guard scan.hasDatabase else { return .invalid(.noDatabase) }
            return .valid(RestorePlan(
                createdAtEpochMillis: manifest.createdAtEpochMillis,
                csvRowCounts: scan.csvRowCounts,
                attachmentCount: scan.attachmentCount,
            ))
        } catch is RestoreException {
            // The scanner only throws this for unsafe (traversal) entry names.
            return .invalid(.unsafeEntry)
        } catch {
            return .invalid(.notAZip)
        }
    }

    // MARK: - Stage

    /**
     * Extracts `database/carcare.db` and the `attachments` entries into the
     * staging directory (wiped first). Throws on anything invalid — on
     * failure nothing is left on disk. The CSVs are merely counted, like on
     * Android: their content lives inside the database this restore swaps in.
     */
    static func stage(
        reader: IosZipReader,
        stagingRoot: URL,
    ) throws -> StagedRestore {
        try? FileManager.default.removeItem(at: stagingRoot)
        do {
            try FileManager.default.createDirectory(at: stagingRoot, withIntermediateDirectories: true)
            let databaseTarget = stagingRoot.appendingPathComponent(Self.stagedDatabaseName, isDirectory: false)
            let attachmentsTarget = stagingRoot.appendingPathComponent(Self.attachmentsDirName, isDirectory: true)
            let scan = try scan(reader: reader) { entry in
                if entry.name == BackupZipFormat.shared.DATABASE_ENTRY {
                    try writeEntry(reader.readEntry(name: entry.name), to: databaseTarget)
                } else {
                    let relative = String(entry.name.dropFirst(BackupZipFormat.shared.ATTACHMENTS_PREFIX.count))
                    try writeEntry(
                        reader.readEntry(name: entry.name),
                        to: attachmentsTarget.appendingPathComponent(relative),
                    )
                }
            }
            guard let manifestText = scan.manifestText, let manifest = parseManifest(manifestText) else {
                throw RestoreException(message: "Backup has no readable manifest")
            }
            guard manifest.app == BackupZipFormat.shared.APP_NAME else {
                throw RestoreException(message: "Backup was made by another app")
            }
            guard FileManager.default.fileExists(atPath: databaseTarget.path) else {
                throw RestoreException(message: "Backup contains no database")
            }
            var isDirectory: ObjCBool = false
            let hasAttachments = FileManager.default.fileExists(
                atPath: attachmentsTarget.path,
                isDirectory: &isDirectory,
            ) && isDirectory.boolValue
            return StagedRestore(
                root: stagingRoot,
                database: databaseTarget,
                attachments: hasAttachments ? attachmentsTarget : nil,
                plan: RestorePlan(
                    createdAtEpochMillis: manifest.createdAtEpochMillis,
                    csvRowCounts: scan.csvRowCounts,
                    attachmentCount: scan.attachmentCount,
                ),
            )
        } catch {
            try? FileManager.default.removeItem(at: stagingRoot)
            throw error
        }
    }

    // MARK: - Perform

    /**
     * Applies the staged data: copy the staged attachments over the current
     * ones, then replace the live db file (removing stale `-wal`/`-shm`
     * sidecars) atomically. The live database is only mutated after
     * everything else succeeded — the CALLER closes it (checkpoint) before
     * this runs and rebuilds the container after, success or failure.
     */
    static func perform(
        staged: StagedRestore,
        databaseURL: URL,
        filesDirectory: URL,
    ) throws {
        defer { staged.cleanup() }
        guard FileManager.default.fileExists(atPath: staged.database.path) else {
            throw RestoreException(message: "Staged database is missing")
        }
        try copyAttachments(from: staged.attachments, filesDirectory: filesDirectory)
        // The db swap comes LAST: every step above can still fail without
        // the live database having been touched.
        try replaceDatabase(staged.database, with: databaseURL)
    }

    // MARK: - Internals

    /// What one pass over the archive learned — Android's `BackupScan`.
    private struct BackupScan {
        var sawAnyEntry = false
        var manifestText: String?
        var hasDatabase = false
        var attachmentCount = 0
        var csvRowCounts: [String: Int] = [:]
    }

    /**
     * Classifies every entry once (the Android `scanBackup` pass);
     * `extract` is invoked for the database and attachment entries so stage
     * can write them while validate passes nil. Throws RestoreException on
     * unsafe (traversal) entry names and ZipFormatException (up as-is) for
     * unreadable bodies.
     */
    private static func scan(
        reader: IosZipReader,
        extract: ((Entry) throws -> Void)? = nil,
    ) throws -> BackupScan {
        var scan = BackupScan()
        for entry in reader.entries() {
            let name = entry.name
            guard IosZipReader.companion.isSafeEntryName(name: name) else {
                throw RestoreException(message: "Unsafe entry in backup: \(name)")
            }
            scan.sawAnyEntry = true
            if entry.isDirectory { continue }
            if name == BackupZipFormat.shared.MANIFEST_ENTRY {
                // Lossy decode like Android's decodeToString — a corrupted
                // manifest falls through to BAD_MANIFEST via the regex, not
                // to a phantom NO_MANIFEST.
                scan.manifestText = String(decoding: KotlinBridge.data(from: try reader.readEntry(name: name)), as: UTF8.self)
            } else if name == BackupZipFormat.shared.DATABASE_ENTRY {
                scan.hasDatabase = true
                try extract?(entry)
            } else if name.hasPrefix(BackupZipFormat.shared.ATTACHMENTS_PREFIX) {
                if name.count > BackupZipFormat.shared.ATTACHMENTS_PREFIX.count {
                    scan.attachmentCount += 1
                    try extract?(entry)
                }
            } else if name.hasSuffix(".csv"), !name.contains("/") {
                scan.csvRowCounts[name] = csvRowCount(of: KotlinBridge.data(from: try reader.readEntry(name: name)))
            }
        }
        return scan
    }

    /** Overwrite-by-name attachment copy — the Android `copyAttachments`. */
    private static func copyAttachments(
        from attachments: URL?,
        filesDirectory: URL,
    ) throws {
        guard let attachments else { return }
        let fileManager = FileManager.default
        let targetRoot = filesDirectory.appendingPathComponent(Self.attachmentsDirName, isDirectory: true)
        guard let enumerator = fileManager.enumerator(at: attachments, includingPropertiesForKeys: nil) else { return }
        for case let source as URL in enumerator {
            var isDirectory: ObjCBool = false
            guard fileManager.fileExists(atPath: source.path, isDirectory: &isDirectory),
                  !isDirectory.boolValue else { continue }
            let relative = String(source.path.dropFirst(attachments.path.count + 1))
            let target = targetRoot.appendingPathComponent(relative)
            try fileManager.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? fileManager.removeItem(at: target)
            try fileManager.copyItem(at: source, to: target)
        }
    }

    /**
     * Copy beside the target first, delete the OLD database's sidecars (they
     * must not survive next to the new file — SQLite would replay them onto a
     * mismatched db), then swap atomically with copy fallbacks — the exact
     * Android `replaceDatabase` ladder.
     */
    private static func replaceDatabase(
        _ stagedDatabase: URL,
        with live: URL,
    ) throws {
        let fileManager = FileManager.default
        try fileManager.createDirectory(at: live.deletingLastPathComponent(), withIntermediateDirectories: true)
        let temporary = URL(fileURLWithPath: live.path + Self.tempSuffix)
        try? fileManager.removeItem(at: temporary)
        try fileManager.copyItem(at: stagedDatabase, to: temporary)
        for suffix in Self.sidecarSuffixes {
            try? fileManager.removeItem(at: URL(fileURLWithPath: live.path + suffix))
        }
        do {
            _ = try fileManager.replaceItemAt(live, withItemAt: temporary)
        } catch {
            try? fileManager.removeItem(at: live)
            do {
                try fileManager.moveItem(at: temporary, to: live)
            } catch {
                try fileManager.copyItem(at: temporary, to: live)
                try? fileManager.removeItem(at: temporary)
            }
        }
    }

    /** Writes one decompressed entry to [target], creating parent directories. */
    private static func writeEntry(
        _ bytes: KotlinByteArray,
        to target: URL,
    ) throws {
        try FileManager.default.createDirectory(
            at: target.deletingLastPathComponent(),
            withIntermediateDirectories: true,
        )
        try KotlinBridge.data(from: bytes).write(to: target)
    }

    /** Header-excluded non-blank line count, floored at zero (the Android rule). */
    private static func csvRowCount(of data: Data) -> Int {
        guard let text = String(data: data, encoding: .utf8) else { return 0 }
        let nonBlank = text
            .components(separatedBy: CharacterSet.newlines)
            .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .count
        return max(nonBlank - 1, 0)
    }

    // MARK: - Manifest (the regex parser of BackupRestorer.kt)

    private static let appPattern = try! NSRegularExpression(pattern: "\"app\"\\s*:\\s*\"([^\"]*)\"")
    private static let createdAtPattern = try! NSRegularExpression(pattern: "\"createdAtEpochMillis\"\\s*:\\s*(-?\\d+)")

    /// Minimal reader for the fixed manifest shape `ZipBackupWriter` emits
    /// (`{"app":"...","schemaVersion":1,"createdAtEpochMillis":123,...}`).
    /// No JSON dependency on purpose — null when either field is missing.
    private static func parseManifest(_ text: String) -> (app: String, createdAtEpochMillis: Int64)? {
        let whole = NSRange(text.startIndex..., in: text)
        guard let appMatch = appPattern.firstMatch(in: text, range: whole),
              let app = Range(appMatch.range(at: 1), in: text),
              let createdAtMatch = createdAtPattern.firstMatch(in: text, range: whole),
              let createdAt = Range(createdAtMatch.range(at: 1), in: text),
              let createdAtEpochMillis = Int64(text[createdAt])
        else { return nil }
        return (String(text[app]), createdAtEpochMillis)
    }

    private static let stagedDatabaseName = "carcare.db"
    private static let attachmentsDirName = "attachments"
    private static let tempSuffix = ".restore-tmp"
    private static let sidecarSuffixes = ["-wal", "-shm", "-journal"]
}
