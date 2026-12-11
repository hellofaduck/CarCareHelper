import SwiftUI
import UniformTypeIdentifiers

/// "Backup" section on the Settings tab — the Android backup card
/// (ui/settings/BackupSection.kt) at full zip parity: «Back up now» closes
/// the database cleanly and packs the full backup (manifest + 12 per-entity
/// CSVs + `database/carcare.db` + attachments) through the commonMain
/// `ZipBackupWriter` + K/N `IosZipSink`, handing it to the system file
/// exporter under the BackupPolicy name (a local hand-off — the same
/// no-network shape as the maps URL; the user picks where it goes). The
/// «Restore from backup» action (Android's phone-change restore, independent
/// of any folder config — iOS has none) picks a zip back: validate → confirm
/// dialog → swap, with the close/rebuild container seam replacing Android's
/// process restart. Android's folder binding and daily auto-run stay
/// iOS-absent by design. The existing catalog strings cover everything.
struct BackupSection: View {
    /// Manual DI container from the environment — the CURRENT one at tap
    /// time: the model takes it per invocation, never stores it, so a
    /// container swapped by an earlier export or restore cannot be captured
    /// stale.
    private let dependencies: AppDependencies

    /// The section's state machine (export: idle → running → staged →
    /// result; restore: idle → working → pending → restoring → result),
    /// constructed once per tab lifetime — State keeps it alive across
    /// re-renders, the same role Android's ViewModel plays.
    @State private var model = BackupViewModel()

    /// The restore source chooser (Android's onRestore entry point).
    @State private var showsImporter = false

    init(dependencies: AppDependencies) {
        self.dependencies = dependencies
    }

    var body: some View {
        Section {
            Button {
                model.exportBackup(from: dependencies)
            } label: {
                // Literal per branch — a Text(ternary) would render the raw
                // keys (verbatim-text trap).
                if model.running {
                    Text("backup_running")
                } else {
                    Text("backup_action_backup_now")
                }
            }
            .disabled(model.running)
            // Android places the restore entry point on the same card,
            // independent of the export flow's folder config (which iOS
            // does not have at all).
            Button {
                showsImporter = true
            } label: {
                if case .restoring = model.restorePhase {
                    Text("backup_restore_running")
                } else {
                    Text("backup_restore_action")
                }
            }
            .disabled(model.restoreWorking || model.running)
        } header: {
            Text("backup_section_title")
        }
        .fileExporter(
            isPresented: Binding(
                get: { model.showsExporter },
                set: { model.setExporterPresented($0) },
            ),
            document: model.stagedFile.map(ZipExportDocument.init),
            contentType: .zip,
            // The staged zip's name (CarCareHelper-backup-YYYY-MM-DD.zip)
            // pre-fills the save dialog; the user can rename and choose the
            // destination.
            defaultFilename: model.stagedFile?.lastPathComponent ?? "CarCareHelper-backup.zip",
            onCompletion: { model.finishExport($0) },
        )
        .fileImporter(
            isPresented: $showsImporter,
            // Zip plus the generic archive type: a backup renamed without
            // its extension still imports (Android opens any picked uri).
            allowedContentTypes: [.zip, .archive],
        ) { result in
            switch result {
            case let .success(url):
                model.startRestore(at: url)
            case let .failure(error):
                if let cocoa = error as? CocoaError, cocoa.code == .userCancelled {
                    return
                }
                model.reportRestoreFailure(error)
            }
        }
        // Final "this replaces everything" gate before the staged restore is
        // applied (the RestoreConfirmDialog counterpart): dismissal by any
        // path other than Replace discards the staged files.
        .alert(
            "backup_restore_dialog_title",
            isPresented: Binding(
                get: { model.showsRestoreDialog },
                set: { shown in
                    if !shown {
                        model.decideRestore(confirm: false, from: dependencies)
                    }
                },
            ),
        ) {
            // Error-colored by role: replacing ALL data must never happen
            // by accident, so the destructive word is the loud action.
            Button("backup_restore_dialog_replace", role: .destructive) {
                model.decideRestore(confirm: true, from: dependencies)
            }
            Button("action_cancel", role: .cancel) {}
        } message: {
            Text(restoreDialogMessage)
        }
        // The one-shot confirmation/alert lines (export success/failure,
        // restore invalid/failed/done) — the alert counterpart of Android's
        // post-action snackbars. Dynamic assembled line → the String
        // overload renders it verbatim (correct: it is real text, not a key
        // literal).
        .alert(
            model.resultLine ?? "",
            isPresented: Binding(
                get: { model.resultLine != nil },
                set: { _ in model.dismissResult() },
            ),
        ) {}
    }

    /// The confirm dialog's body (RestoreConfirmDialog.kt's three lines):
    /// the backup's date, the replace-all warning and the vehicle count.
    private var restoreDialogMessage: String {
        guard let plan = model.pendingPlan else { return "" }
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        let date = formatter.string(from: Date(timeIntervalSince1970: Double(plan.createdAtEpochMillis) / 1000))
        var lines = [ImportFormatters.format("backup_restore_dialog_from", date)]
        lines.append(ImportFormatters.localized("backup_restore_dialog_warning"))
        if let vehicles = plan.vehicleCount {
            lines.append(ImportFormatters.format("backup_restore_dialog_vehicles", vehicles))
        }
        return lines.joined(separator: "\n")
    }
}

/// The staged backup zip as a FileDocument, for the system file exporter
/// (which writes `FileWrapper`s, not URLs): the wrapper simply carries the
/// staged file's bytes to the user-chosen destination. `.zip` as the
/// declared type — the backup IS a zip archive (the v1 `.data` raw-database
/// document is gone with the raw export).
@MainActor
struct ZipExportDocument: FileDocument {
    nonisolated static let readableContentTypes: [UTType] = [.zip]
    nonisolated static let writableContentTypes: [UTType] = [.zip]

    private let url: URL

    init(url: URL) {
        self.url = url
    }

    /// Read side — never used: the exporter only WRITES this document, and
    /// the app never opens a ZipExportDocument from disk (restores go
    /// through the file importer instead).
    init(configuration: ReadConfiguration) throws {
        throw CocoaError(.featureUnsupported)
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        try FileWrapper(url: url)
    }
}
