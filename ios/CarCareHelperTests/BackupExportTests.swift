import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Tests for the Settings "Backup" section's export mechanics: the staged
/// database copy (`-wal`/`-shm` sibling handling), the close→copy→reopen
/// sequencing against a REAL temporary Room database built through
/// AppDependencies — writing a vehicle, closing, staging the file, reopening
/// the COPY and asserting the vehicle survives proves the WAL checkpoint
/// round trip end-to-end (the scope `IosAppContainer.close` documents) — and
/// the v2 view-model state machine: the export lands the full backup zip
/// (`BackupZipExport`) named by BackupPolicy and hands a working successor to
/// the app. The restore state machine has its own suite (`BackupRestoreTests`).
@MainActor
struct BackupExportTests {

    // MARK: - Fixtures

    private func makeTempDirectory() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-backup-tests-\(UUID().uuidString)", isDirectory: true)
        // Plain `Data.write(to:)` (non-atomic) needs the parent directory —
        // the container-based fixtures get theirs from AppDependencies' init.
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        return root
    }

    private func seedVehicle(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: name,
                make: "",
                model: "",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            ),
        )
        return id.int64Value
    }

    /// Polls the view model's async flow to settle (the export runs in a
    /// Task on the main actor; yielding lets it run between checks).
    private func waitUntil(
        timeoutNanoseconds: UInt64 = 5_000_000_000,
        condition: @MainActor () -> Bool,
    ) async -> Bool {
        let step: UInt64 = 10_000_000 // 10 ms
        var elapsed: UInt64 = 0
        while !condition() {
            if elapsed >= timeoutNanoseconds { return false }
            try? await Task.sleep(nanoseconds: step)
            elapsed += step
        }
        return true
    }

    // MARK: - Sibling copy (a not-cleanly-closed database's WAL trio)

    @Test("stageCopy carries -wal/-shm siblings when they still exist")
    func stageCopyCarriesSiblings() throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let db = root.appendingPathComponent("carcare.db", isDirectory: false)
        try Data([0x01]).write(to: db)
        try Data([0x02]).write(to: URL(fileURLWithPath: db.path + "-wal"))
        try Data([0x03]).write(to: URL(fileURLWithPath: db.path + "-shm"))
        let stagedDir = root.appendingPathComponent("staged", isDirectory: true)

        let staged = try BackupExport.stageCopy(of: db, into: stagedDir, as: "carcare-test.db")

        #expect(try Data(contentsOf: staged) == Data([0x01]))
        #expect(try Data(contentsOf: URL(fileURLWithPath: staged.path + "-wal")) == Data([0x02]))
        #expect(try Data(contentsOf: URL(fileURLWithPath: staged.path + "-shm")) == Data([0x03]))
    }

    @Test("stageCopy replaces a leftover stage of the same name")
    func stageCopyReplacesStaleStage() throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let db = root.appendingPathComponent("carcare.db", isDirectory: false)
        try Data([0x0A]).write(to: db)
        let stagedDir = root.appendingPathComponent("staged", isDirectory: true)
        try FileManager.default.createDirectory(at: stagedDir, withIntermediateDirectories: true)
        let stale = stagedDir.appendingPathComponent("carcare-test.db", isDirectory: false)
        try Data([0x66]).write(to: stale)

        let staged = try BackupExport.stageCopy(of: db, into: stagedDir, as: "carcare-test.db")

        #expect(try Data(contentsOf: staged) == Data([0x0A]))
    }

    @Test("stageCopy throws on a missing database file")
    func stageCopyThrowsOnMissingSource() throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        #expect(throws: (any Error).self) {
            try BackupExport.stageCopy(
                of: root.appendingPathComponent("missing.db", isDirectory: false),
                into: root,
                as: "carcare-test.db",
            )
        }
    }

    // MARK: - Close → copy → reopen round trip (the checkpoint proof)

    @Test("close, stage, reopen the copy: the written vehicle survives")
    func checkpointRoundTrip() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let databaseURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        let original = AppDependencies(databaseURL: databaseURL)
        let id = try await seedVehicle(in: original, name: "Checkpoint")

        // The exact export sequencing the view model runs: clean close (the
        // documented WAL checkpoint), then stage while the pool is closed.
        original.closeDatabase()
        let staged = try BackupExport.stageCopy(
            of: databaseURL,
            into: root.appendingPathComponent("staged", isDirectory: true),
            as: BackupExport.stagedDatabaseName,
        )
        // A clean close leaves no WAL/SHM behind: the single staged file is
        // a complete database.
        #expect(!FileManager.default.fileExists(atPath: staged.path + "-wal"))
        #expect(!FileManager.default.fileExists(atPath: staged.path + "-shm"))

        // Reopen the COPY: the vehicle written before the close is in it —
        // proof the close checkpointed everything into the copied file.
        let reopened = AppDependencies(databaseURL: staged)
        let copied = try await reopened.vehicleRepository.getAll()
        #expect(copied.map(\.name) == ["Checkpoint"])
        #expect(copied.first?.id == id)

        // The swap seam: a fresh container rebuilt at the ORIGINAL url sees
        // the same vehicle, and the hand-off successor is recorded for the
        // app root (CarCareHelperApp's onChange).
        let fresh = original.rebuildAfterClose()
        #expect(original.successor === fresh)
        let rebuilt = try await fresh.vehicleRepository.getAll()
        #expect(rebuilt.map(\.name) == ["Checkpoint"])
    }

    // MARK: - View-model state machine

    @Test("exportBackup stages the backup zip and hands a working successor to the app")
    func exportHappyPathStagesAndHandsOff() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        _ = try await seedVehicle(in: dependencies, name: "Alpha")
        let model = BackupViewModel()

        model.exportBackup(from: dependencies)
        let settled = await waitUntil { model.stagedFile != nil }
        #expect(settled)

        let staged = try #require(model.stagedFile)
        #expect(model.showsExporter)
        #expect(FileManager.default.fileExists(atPath: staged.path))
        #expect(staged.lastPathComponent == BackupZipExport.backupFileName())
        // The zip is parseable and starts with the manifest.
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: try Data(contentsOf: staged)))
        #expect(try #require(reader.entries().first).name == "manifest.json")
        // The rebuilt container serves the same file and sees the data.
        let fresh = try #require(dependencies.successor)
        #expect(try await fresh.vehicleRepository.getAll().map(\.name) == ["Alpha"])

        // The exporter reports a save under a user-chosen name: the staged
        // temp is cleaned up and the confirmation carries the SAVED name.
        let savedName = "chosen-\(staged.lastPathComponent)"
        model.finishExport(.success(root.appendingPathComponent(savedName, isDirectory: false)))
        #expect(model.stagedFile == nil)
        #expect(!model.showsExporter)
        let line = try #require(model.resultLine)
        #expect(line.contains(savedName))
        #expect(!line.contains("backup_result_success"))
        #expect(!FileManager.default.fileExists(atPath: staged.path))
    }

    @Test("a cancelled export stays silent and cleans the stage")
    func exportCancelStaysSilent() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let dependencies = AppDependencies(
            databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false),
        )
        _ = try await seedVehicle(in: dependencies, name: "Alpha")
        let model = BackupViewModel()
        model.exportBackup(from: dependencies)
        let settled = await waitUntil { model.stagedFile != nil }
        #expect(settled)
        let staged = try #require(model.stagedFile)

        model.finishExport(.failure(CocoaError(.userCancelled)))

        #expect(model.resultLine == nil)
        #expect(!FileManager.default.fileExists(atPath: staged.path))
    }

    @Test("a failed staging still rebuilds the container and reports the failure")
    func exportFailureRebuildsAndReports() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let databaseURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        let dependencies = AppDependencies(databaseURL: databaseURL)
        _ = try await seedVehicle(in: dependencies, name: "Survivor")
        // Pull the SQLite trio out from under the (still open) pool —
        // staging will fail after the clean close, with no WAL left to
        // checkpoint against a missing main file.
        try FileManager.default.removeItem(at: databaseURL)
        try? FileManager.default.removeItem(at: URL(fileURLWithPath: databaseURL.path + "-wal"))
        try? FileManager.default.removeItem(at: URL(fileURLWithPath: databaseURL.path + "-shm"))
        let model = BackupViewModel()

        model.exportBackup(from: dependencies)
        let failed = await waitUntil { model.resultLine != nil }
        #expect(failed)

        #expect(model.stagedFile == nil)
        #expect(!model.showsExporter)
        let line = try #require(model.resultLine)
        #expect(!line.contains("backup_result_failed"))
        // The closed container was rebuilt anyway: the fresh one serves the
        // same URL (re-creating the file on demand) and is recorded as the
        // app root's hand-off.
        let fresh = try #require(dependencies.successor)
        let rebuilt = try await fresh.vehicleRepository.getAll()
        #expect(rebuilt.isEmpty)
    }
}
