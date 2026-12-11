import Foundation
import Observation
import Shared

/// Pure backup-export mechanics (the `TimelineMerge`/`ImportFormatters`
/// file-level style): the staged-file naming and the close→copy sequencing,
/// unit-testable without SwiftUI or the view model.
///
/// iOS backup v2 exports Android's full zip (manifest + 12 per-entity CSVs +
/// `database/carcare.db` + attachments — `BackupZipExport`); the raw-`.db`
/// export of v1 is replaced. What the port keeps unchanged is the checkpoint
/// discipline: the export always runs on a cleanly CLOSED database
/// (`IosAppContainer.close` checkpoints the WAL), so the staged single file
/// is a complete, restore-ready snapshot (binary-compatible with Android's
/// bundled driver — backups restore across platforms).
enum BackupExport {
    /// The staged database COPY name inside the staging directory — its
    /// bytes become the zip's `database/carcare.db` entry; the zip itself is
    /// named by BackupPolicy through `BackupZipExport.backupFileName`.
    static let stagedDatabaseName = "carcare.db"

    /// Copies the database file at [databaseURL] — plus any `-wal`/`-shm`
    /// siblings still present — into [destinationDirectory] under [fileName],
    /// and returns the staged file URL. A leftover stage of a previous run is
    /// replaced. Throws on any copy failure.
    ///
    /// After the clean close (`AppDependencies.closeDatabase`) the siblings
    /// should be gone — Room's close checkpointed the WAL into the main file
    /// and SQLite removed them. They are copied when present anyway (a
    /// half-opened leftover, an external reader re-creating them between
    /// close and copy), so the staged folder is a complete SQLite trio
    /// either way; a sibling never silently lacks its WAL.
    static func stageCopy(
        of databaseURL: URL,
        into destinationDirectory: URL,
        as fileName: String,
    ) throws -> URL {
        let fileManager = FileManager.default
        try fileManager.createDirectory(
            at: destinationDirectory,
            withIntermediateDirectories: true,
        )
        let destination = destinationDirectory
            .appendingPathComponent(fileName, isDirectory: false)
        try? fileManager.removeItem(at: destination)
        try fileManager.copyItem(at: databaseURL, to: destination)
        for suffix in ["-wal", "-shm"] {
            let sibling = URL(fileURLWithPath: databaseURL.path + suffix)
            guard fileManager.fileExists(atPath: sibling.path) else { continue }
            let stagedSibling = URL(fileURLWithPath: destination.path + suffix)
            try? fileManager.removeItem(at: stagedSibling)
            try fileManager.copyItem(at: sibling, to: stagedSibling)
        }
        return destination
    }
}

/// State of the restore-from-backup flow (Android's `RestoreUiState`):
/// working (validating/staging the picked archive), pending (the staged
/// payload awaiting the confirm dialog) and restoring (the final swap).
enum RestorePhase {
    case idle
    case working
    case pending(StagedRestore)
    case restoring
}

/// State machine of the Settings "Backup" section: two flows on one card.
/// Export: idle → running → staged (system file exporter) → result. Restore
/// (Android's startRestore/decideRestore): idle → working → pending (confirm
/// dialog) → restoring → result. No app restart is needed anywhere — the
/// close/rebuild seam below re-fills the environment instead.
///
/// The model deliberately holds NO `AppDependencies` reference: the section
/// hands the CURRENT environment container over per invocation
/// (`exportBackup(from:)` / `decideRestore(confirm:from:)`), so a container
/// swapped by an earlier flow is never captured stale. The run itself must
/// use the container it was given — closing and rebuilding the very object
/// whose database is open.
///
/// Subscription safety (documented on `AppDependencies`): the close/rebuild
/// swap is only safe while no other tab holds a live Room reader. Settings is
/// the swap's only entry point, and a TabView has torn down every off-screen
/// tab by then — each tab's `onDisappear { model.stop() }` cancelled its Flow
/// subscriptions (TimelineTabView, PartsTabView, PlanTabView, ServicesTabView;
/// the profile/stats covers nested in Timeline do the same), so no
/// subscription can observe the closing container.
@Observable
@MainActor
final class BackupViewModel {
    /// True while the export runs (close→stage→zip assembly); the section
    /// disables the export button and labels it backup_running.
    private(set) var running = false
    /// True while the system file exporter presents the staged file
    /// (`stagedFile` is its payload).
    private(set) var showsExporter = false
    /// The staged export file waiting for (or travelling through) the system
    /// file exporter. Deleted as soon as the exporter hands back a result.
    private(set) var stagedFile: URL?
    /// The one-shot confirmation/alert line, assembled catalog-style; non-nil
    /// presents it. Carries export outcomes AND every restore outcome.
    private(set) var resultLine: String?
    /// The restore flow's phase (Android's `RestoreUiState`).
    private(set) var restorePhase: RestorePhase = .idle

    /// True while restore validate/stage or the final swap runs — both
    /// section buttons disable together (Android's restore.working gate).
    var restoreWorking: Bool {
        if case .working = restorePhase { return true }
        if case .restoring = restorePhase { return true }
        return false
    }

    /// True while a staged payload awaits confirmation — the confirm dialog.
    var showsRestoreDialog: Bool {
        if case .pending = restorePhase { return true }
        return false
    }

    /// The pending staged payload's summary — the dialog's body.
    var pendingPlan: RestorePlan? {
        if case let .pending(staged) = restorePhase { return staged.plan }
        return nil
    }

    // MARK: - Export (Android-parity zip)

    /// Runs one export — the close→copy→assemble sequence: close the
    /// database cleanly (CHECKPOINT), stage `carcare.db` in the temp
    /// directory, rebuild the container at the same URL (ALWAYS — on the
    /// failure path too, a closed container must never stay installed), then
    /// read every row through the FRESH container's repositories and pack
    /// the full backup zip (manifest + 12 CSVs + db entry + attachments,
    /// `BackupZipExport.assemble`) under the BackupPolicy name. The staged
    /// database copy is deleted once it has travelled into the zip.
    func exportBackup(from dependencies: AppDependencies) {
        guard !running else { return }
        running = true
        Task {
            defer { running = false }
            dependencies.closeDatabase()
            let stagedDatabase = Result {
                try BackupExport.stageCopy(
                    of: dependencies.databaseURL,
                    into: Self.stagingDirectory(),
                    as: BackupExport.stagedDatabaseName,
                )
            }
            let fresh = dependencies.rebuildAfterClose()
            switch stagedDatabase {
            case let .failure(error):
                resultLine = ImportFormatters.format("backup_result_failed", error.localizedDescription)
            case let .success(stagedDatabaseURL):
                do {
                    let zipURL = try await BackupZipExport.assemble(
                        from: fresh,
                        stagedDatabase: stagedDatabaseURL,
                        filesDirectory: Self.documentsDirectory(),
                        into: Self.stagingDirectory(),
                    )
                    // The db copy's bytes live inside the zip now; the zip
                    // file is the exporter's payload.
                    try? FileManager.default.removeItem(at: stagedDatabaseURL)
                    stagedFile = zipURL
                    showsExporter = true
                } catch {
                    resultLine = ImportFormatters.format("backup_result_failed", error.localizedDescription)
                    try? FileManager.default.removeItem(at: stagedDatabaseURL)
                }
            }
        }
    }

    /// The system file exporter finished with [result]. The presentation
    /// flag clears here too — normally the system has already flipped the
    /// Binding (setExporterPresented), but the completion is the
    /// authoritative end of the flow and must leave the state machine idle.
    /// The staged temp file is removed either way (the exporter already
    /// wrote its copy on success); a user cancellation stays silent — the
    /// mirror of the importer's cancelled-picker handling. Success shows
    /// backup_result_success with the saved file's name; a write failure
    /// shows backup_result_failed.
    func finishExport(_ result: Result<URL, any Error>) {
        if let staged = stagedFile {
            try? FileManager.default.removeItem(at: staged)
        }
        stagedFile = nil
        showsExporter = false
        switch result {
        case let .success(url):
            resultLine = ImportFormatters.format(
                "backup_result_success",
                url.lastPathComponent,
            )
        case let .failure(error):
            if let cocoa = error as? CocoaError, cocoa.code == .userCancelled {
                return
            }
            resultLine = ImportFormatters.format(
                "backup_result_failed",
                error.localizedDescription,
            )
        }
    }

    /// Clears the one-shot result line (the alert's dismissal).
    func dismissResult() {
        resultLine = nil
    }

    /// The exporter's presentation flag, writable for its Binding — the
    /// system flips it to false when the save dialog dismisses
    /// (ImportSection's acknowledge-style Binding(get:set:) pattern; the
    /// @Observable state itself stays read-only to the section).
    func setExporterPresented(_ presented: Bool) {
        showsExporter = presented
    }

    // MARK: - Restore (Android-parity zip restore)

    /// Raises the one-shot restore-failed line from the section — the source
    /// chooser itself failing (other than a user cancellation) reports the
    /// same failed line as a failing stage (Android has no counterpart: its
    /// system picker never errors out).
    func reportRestoreFailure(_ error: any Error) {
        resultLine = ImportFormatters.format("backup_restore_result_failed", error.localizedDescription)
    }

    /**
     * Starts restoring the picked archive (Android `startRestore`): read it
     * once into the spill file, validate read-only, stage db + attachments
     * into the temp staging directory (nothing live is touched yet) and open
     * the confirm dialog. A structurally unreadable spill or a failed
     * validation surfaces the existing backup_restore_result_invalid line
     * and the flow returns to idle; a stage failure (corrupt bodies) reports
     * backup_restore_result_failed with the reason — no partial mutation
     * ever happened.
     */
    func startRestore(at url: URL) {
        guard !restoreWorking else { return }
        restorePhase = .working
        Task {
            // The spilled archive leaves with the flow, whatever the outcome
            // (Android's spill.discard on every exit).
            defer { try? FileManager.default.removeItem(at: Self.restoreSpillFile()) }
            do {
                // An unreadable pick (or an unreadable archive at all) is the
                // INVALID outcome, exactly like Android's null openBackup —
                // the spill reports every such failure as nil.
                guard let reader = Self.spill(at: url) else {
                    restorePhase = .idle
                    resultLine = ImportFormatters.localized("backup_restore_result_invalid")
                    return
                }
                switch BackupRestore.validate(reader: reader) {
                case .invalid:
                    restorePhase = .idle
                    resultLine = ImportFormatters.localized("backup_restore_result_invalid")
                case .valid:
                    // The stage wipes the staging root first, so a re-pick
                    // while pending replaces the old stage cleanly (the
                    // Android staging-directory discipline).
                    let staged = try BackupRestore.stage(reader: reader, stagingRoot: Self.restoreStagingDirectory())
                    restorePhase = .pending(staged)
                }
            } catch {
                restorePhase = .idle
                resultLine = ImportFormatters.format("backup_restore_result_failed", error.localizedDescription)
            }
        }
    }

    /// The confirm dialog's answer. With [confirm] the staged swap runs
    /// (Android `decideRestore`): close the live database (checkpoint),
    /// copy the staged attachments over the current ones, replace the db
    /// file atomically LAST, then rebuild the container — the successor
    /// assignment re-fills the app's environment instantly, so unlike
    /// Android's RestoreRestarter nothing restarts here; the honest
    /// backup_restore_result_success states only the completion (the old
    /// backup_restore_restarting falsely claimed a restart). The rebuild
    /// runs on the failure path too — a closed container must never stay
    /// installed. Without [confirm] the staged files are discarded.
    func decideRestore(
        confirm: Bool,
        from dependencies: AppDependencies,
    ) {
        guard case let .pending(staged) = restorePhase, !restoreWorking else { return }
        if confirm {
            restorePhase = .restoring
            Task {
                dependencies.closeDatabase()
                do {
                    try BackupRestore.perform(
                        staged: staged,
                        databaseURL: dependencies.databaseURL,
                        filesDirectory: Self.documentsDirectory(),
                    )
                    // The fresh container serves the RESTORED database at
                    // the same URL; recording it as the successor makes the
                    // app root swap its environment.
                    dependencies.rebuildAfterClose()
                    resultLine = ImportFormatters.localized("backup_restore_result_success")
                } catch {
                    dependencies.rebuildAfterClose()
                    resultLine = ImportFormatters.format("backup_restore_result_failed", error.localizedDescription)
                }
                restorePhase = .idle
            }
        } else {
            staged.cleanup()
            restorePhase = .idle
        }
    }

    // MARK: - Directories

    /// The temp directory the staged export lands in; a fixed name so a
    /// same-day re-export replaces the old stage instead of accumulating.
    private static func stagingDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-backup-export", isDirectory: true)
    }

    /// The restore flow's temp root: the spill file and the staging
    /// directory live here (the Android cache/spill layout under tmp).
    private static func restoreDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-restore", isDirectory: true)
    }

    private static func restoreSpillFile() -> URL {
        restoreDirectory().appendingPathComponent(".incoming.zip", isDirectory: false)
    }

    private static func restoreStagingDirectory() -> URL {
        restoreDirectory().appendingPathComponent("staging", isDirectory: true)
    }

    private static func documentsDirectory() -> URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    // MARK: - Spill (the BackupSpillCache counterpart)

    /**
     * Reads the picked archive ONCE — security-scoped — into the spill file
     * and opens the K/N reader over that local copy; validate and stage then
     * re-scan the spilled bytes without touching the picked file again.
     * Nil on ANY failure (unreadable pick, unreadable archive) — the
     * invalid-backup outcome, mirroring Android's null openBackup.
     */
    private static func spill(at url: URL) -> IosZipReader? {
        do {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else { return nil }
            let spill = restoreSpillFile()
            try FileManager.default.createDirectory(
                at: restoreDirectory(),
                withIntermediateDirectories: true,
            )
            try? FileManager.default.removeItem(at: spill)
            try data.write(to: spill)
            return try IosZipReader.companion.fromFile(path: spill.path)
        } catch {
            return nil
        }
    }
}
