import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Tests for the Android-parity zip restore (the `BackupRestore` state
/// machine: validate → stage → perform) and the export assembly
/// (`BackupZipExport`): every invalid reason on its own fixture, the
/// stage-to-disk extraction with the traversal guard, the swap against REAL
/// temporary Room databases (the isolated-temp-DB pattern of
/// `BackupExportTests` — the successor container must see the restored rows
/// with the sidecars gone), and the export's entry list against a seeded
/// container. Fixtures are built through the production writer (`ZipFixtures`).
@MainActor
struct BackupRestoreTests {

    // MARK: - Fixtures

    private func makeTempDirectory() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-restore-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func reader(of data: Data) throws -> IosZipReader {
        try IosZipReader(archive: KotlinBridge.bytes(from: data))
    }

    /// Polls the view model's async flow to settle (Tasks inherit the main
    /// actor; yielding lets them run between checks).
    private func waitUntil(
        timeoutNanoseconds: UInt64 = 2_000_000_000,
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

    private func writeFixture(
        _ data: Data,
        to directory: URL,
        name: String = "picked.zip",
    ) throws -> URL {
        let url = directory.appendingPathComponent(name, isDirectory: false)
        try data.write(to: url)
        return url
    }

    // MARK: - Validate: the invalid reasons

    @Test("validate: every invalid fixture maps to its reason")
    func validateReasons() throws {
        // Raw fixtures: the production writer cannot express these states —
        // it ALWAYS emits its own valid manifest.json first.
        func validation(_ entries: [(name: String, bytes: Data)]) throws -> RestoreValidation {
            BackupRestore.validate(reader: try reader(of: RawZip.make(entries: entries)))
        }
        let csv = ("vehicles.csv", Data("id;name\n1;Audi\n".utf8))
        // An entryless archive is the not-a-zip case (the Android rule).
        #expect(try validation([]) == .invalid(.notAZip))
        #expect(try validation([csv]) == .invalid(.noManifest))
        #expect(try validation([
            ("manifest.json", Data("not json at all".utf8)),
            csv,
            ("database/carcare.db", Data("db".utf8)),
        ]) == .invalid(.badManifest))
        #expect(try validation([
            ("manifest.json", ZipFixtures.manifestJson(app: "OtherApp")),
            ("database/carcare.db", Data("db".utf8)),
        ]) == .invalid(.wrongApp))
        #expect(try validation([
            ("manifest.json", ZipFixtures.manifestJson()),
            csv,
        ]) == .invalid(.noDatabase))
        // The traversal fixtures — manifest and db are fine, one entry escapes.
        #expect(try validation([
            ("manifest.json", ZipFixtures.manifestJson()),
            ("database/carcare.db", Data("db".utf8)),
            ("../evil.txt", Data("escaped".utf8)),
        ]) == .invalid(.unsafeEntry))
        #expect(try validation([
            ("manifest.json", ZipFixtures.manifestJson()),
            ("database/carcare.db", Data("db".utf8)),
            ("/abs/path.txt", Data("escaped".utf8)),
        ]) == .invalid(.unsafeEntry))
    }

    @Test("validate: the valid fixture yields the confirm-dialog plan")
    func validatePlan() throws {
        guard case let .valid(plan) = BackupRestore.validate(reader: try reader(of: ZipFixtures.validBackupData()))
        else {
            Issue.record("the valid fixture must validate")
            return
        }
        #expect(plan.createdAtEpochMillis == ZipFixtures.manifestCreatedAt)
        #expect(plan.vehicleCount == 2)
        #expect(plan.attachmentCount == 2)
        #expect(plan.csvRowCounts == ["vehicles.csv": 2])
    }

    // MARK: - Stage: extraction into the staging directory

    @Test("stage: extracts only the db and the attachments, nested paths included")
    func stageExtracts() throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let staging = root.appendingPathComponent("staging", isDirectory: true)

        let staged = try BackupRestore.stage(reader: reader(of: ZipFixtures.validBackupData()), stagingRoot: staging)

        #expect(staged.plan.vehicleCount == 2)
        #expect(staged.plan.attachmentCount == 2)
        #expect(try Data(contentsOf: staged.database) == Data("SQLite fixture db bytes".utf8))
        let attachments = try #require(staged.attachments)
        #expect(
            try Data(contentsOf: attachments.appendingPathComponent("photo.jpg")) == Data([0x01, 0x02, 0x03]),
        )
        #expect(
            try String(contentsOf: attachments.appendingPathComponent("docs/readme.txt"), encoding: .utf8) == "hello",
        )
        // The CSVs are counted, not extracted.
        #expect(!FileManager.default.fileExists(atPath: staging.appendingPathComponent("vehicles.csv").path))

        staged.cleanup()
        #expect(!FileManager.default.fileExists(atPath: staging.path))
    }

    @Test("stage: a traversal fixture throws and leaves nothing on disk")
    func stageTraversalRejected() throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let staging = root.appendingPathComponent("staging", isDirectory: true)
        let entries: [(name: String, bytes: Data)] = [
            ("database/carcare.db", Data("db".utf8)),
            ("attachments/../../evil.txt", Data("escaped".utf8)),
        ]

        #expect(throws: RestoreException.self) {
            try BackupRestore.stage(reader: reader(of: ZipFixtures.makeZip(entries: entries)), stagingRoot: staging)
        }
        #expect(!FileManager.default.fileExists(atPath: staging.path))
        #expect(!FileManager.default.fileExists(atPath: root.appendingPathComponent("evil.txt").path))
    }

    // MARK: - Perform: the swap against real temporary Room databases

    @Test("perform: the successor container sees the restored rows and no sidecars")
    func performSwapsTheDatabase() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }

        // The db INSIDE the backup: a different container's data.
        let source = AppDependencies(databaseURL: root.appendingPathComponent("source.db", isDirectory: false))
        _ = try await seedVehicle(in: source, name: "RestoredAlpha")
        source.closeDatabase()
        let restoredDb = try Data(contentsOf: source.databaseURL)

        // The LIVE side: another container, its own vehicle, one old attachment.
        let liveURL = root.appendingPathComponent("live.db", isDirectory: false)
        let live = AppDependencies(databaseURL: liveURL)
        _ = try await seedVehicle(in: live, name: "CurrentBeta")
        let documents = root.appendingPathComponent("documents", isDirectory: true)
        try FileManager.default.createDirectory(
            at: documents.appendingPathComponent("attachments", isDirectory: true),
            withIntermediateDirectories: true,
        )
        try Data("stale".utf8).write(to: documents.appendingPathComponent("attachments/old.txt"))
        live.closeDatabase()

        let zip = ZipFixtures.makeZip(entries: [
            ("manifest.json", ZipFixtures.manifestJson()),
            ("database/carcare.db", restoredDb),
            ("attachments/new.txt", Data("restored".utf8)),
        ])
        let staged = try BackupRestore.stage(reader: reader(of: zip), stagingRoot: root.appendingPathComponent("staging"))

        try BackupRestore.perform(staged: staged, databaseURL: liveURL, filesDirectory: documents)

        // The OLD database's sidecars must not survive next to the new file —
        // asserted BEFORE the successor reopens (a fresh open re-creates its
        // own WAL sidecars, which is expected and healthy).
        #expect(!FileManager.default.fileExists(atPath: liveURL.path + "-wal"))
        #expect(!FileManager.default.fileExists(atPath: liveURL.path + "-shm"))
        #expect(!FileManager.default.fileExists(atPath: liveURL.path + "-journal"))
        let fresh = live.rebuildAfterClose()
        let vehicles = try await fresh.vehicleRepository.getAll()
        #expect(vehicles.map(\.name) == ["RestoredAlpha"])
        // The staged attachment landed under the files dir; the old file is untouched.
        #expect(
            try String(contentsOf: documents.appendingPathComponent("attachments/new.txt"), encoding: .utf8)
                == "restored",
        )
        #expect(
            try String(contentsOf: documents.appendingPathComponent("attachments/old.txt"), encoding: .utf8)
                == "stale",
        )
        // perform cleans the stage (the Android finally).
        #expect(!FileManager.default.fileExists(atPath: root.appendingPathComponent("staging").path))
    }

    // MARK: - Export assembly

    @Test("export: manifest first + 12 CSVs + db entry + attachments under the policy name")
    func exportContents() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let dependencies = AppDependencies(databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false))
        let documents = root.appendingPathComponent("documents", isDirectory: true)
        try FileManager.default.createDirectory(at: documents, withIntermediateDirectories: true)
        let vehicleId = try await seedVehicle(in: dependencies, name: "AudiExport")
        let photo = Data([0xDE, 0xAD, 0xBE, 0xEF])
        try FileManager.default.createDirectory(
            at: documents.appendingPathComponent("attachments", isDirectory: true),
            withIntermediateDirectories: true,
        )
        try photo.write(to: documents.appendingPathComponent("attachments/photo.jpg"))
        _ = try await dependencies.attachmentRepository.add(
            params: AttachmentParams(
                ownerType: .vehicle,
                ownerId: vehicleId,
                fileName: "attachments/photo.jpg",
                mimeType: "image/jpeg",
                createdAtEpochDay: 20_000,
            ),
        )

        // The view model's sequencing: clean close → stage the db → rebuild.
        dependencies.closeDatabase()
        let stagedDatabase = try BackupExport.stageCopy(
            of: dependencies.databaseURL,
            into: root.appendingPathComponent("stage", isDirectory: true),
            as: BackupExport.stagedDatabaseName,
        )
        let fresh = dependencies.rebuildAfterClose()
        // A fixed UTC noon on 2026-03-05 — the policy date format is pinned below.
        let now = Date(timeIntervalSince1970: 1_772_719_200)
        let zipURL = try await BackupZipExport.assemble(
            from: fresh,
            stagedDatabase: stagedDatabase,
            filesDirectory: documents,
            into: root.appendingPathComponent("export", isDirectory: true),
            now: now,
            timeZone: TimeZone(identifier: "UTC")!,
        )

        #expect(zipURL.lastPathComponent == "CarCareHelper-backup-2026-03-05.zip")
        let reader = try IosZipReader(archive: KotlinBridge.bytes(from: try Data(contentsOf: zipURL)))
        #expect(reader.entries().map(\.name) == [
            "manifest.json",
            "vehicles.csv",
            "operations.csv",
            "parts.csv",
            "tiresets.csv",
            "tire-set-events.csv",
            "insurances.csv",
            "odometer.csv",
            "operation-items.csv",
            "planned-maintenance.csv",
            "service-presets.csv",
            "oil-checks.csv",
            "oil-reminders.csv",
            "database/carcare.db",
            "attachments/photo.jpg",
        ])
        let manifest = String(decoding: KotlinBridge.data(from: try reader.readEntry(name: "manifest.json")), as: UTF8.self)
        #expect(manifest.contains("\"app\":\"CarCareHelper\""))
        #expect(manifest.contains("\"files\":[\"vehicles.csv\""))
        let vehiclesCsv = String(decoding: KotlinBridge.data(from: try reader.readEntry(name: "vehicles.csv")), as: UTF8.self)
        #expect(vehiclesCsv.contains("AudiExport"))
        #expect(KotlinBridge.data(from: try reader.readEntry(name: "attachments/photo.jpg")) == photo)
        // The db entry carries a real SQLite snapshot (the staged copy).
        let dbBytes = KotlinBridge.data(from: try reader.readEntry(name: "database/carcare.db"))
        #expect(dbBytes.starts(with: Data("SQLite format 3\u{00}".utf8)))
    }

    @Test("the backup file name follows the local day in the given zone (BackupPolicy)")
    func backupFileNameFollowsZone() {
        let zone = TimeZone(secondsFromGMT: 5 * 3600)!
        // 2026-03-05T14:00Z is 2026-03-05 19:00 in +05:00 — same local day.
        let noon = Date(timeIntervalSince1970: 1_772_719_200)
        #expect(BackupZipExport.backupFileName(now: noon, timeZone: zone) == "CarCareHelper-backup-2026-03-05.zip")
        // 2026-03-05T20:00Z is already 2026-03-06 01:00 in +05:00 — rolls over.
        let late = Date(timeIntervalSince1970: 1_772_740_800)
        #expect(BackupZipExport.backupFileName(now: late, timeZone: zone) == "CarCareHelper-backup-2026-03-06.zip")
        // UTC: both instants stay on 2026-03-05.
        let utc = TimeZone(identifier: "UTC")!
        #expect(BackupZipExport.backupFileName(now: noon, timeZone: utc) == "CarCareHelper-backup-2026-03-05.zip")
        #expect(BackupZipExport.backupFileName(now: late, timeZone: utc) == "CarCareHelper-backup-2026-03-05.zip")
    }

    // MARK: - View-model restore state machine

    @Test("startRestore → pending plan → cancel discards the stage")
    func restorePendingAndCancel() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        let dependencies = AppDependencies(databaseURL: root.appendingPathComponent("carcare.db", isDirectory: false))
        let picked = try writeFixture(ZipFixtures.validBackupData(), to: root)
        let model = BackupViewModel()

        model.startRestore(at: picked)
        let presented = await waitUntil { model.showsRestoreDialog }
        #expect(presented)
        #expect(model.pendingPlan?.vehicleCount == 2)
        #expect(model.pendingPlan?.attachmentCount == 2)

        model.decideRestore(confirm: false, from: dependencies)
        #expect(!model.showsRestoreDialog)
        #expect(!FileManager.default.fileExists(atPath: root.appendingPathComponent("staging", isDirectory: true).path))
    }

    @Test("decideRestore(true): the successor environment serves the restored database")
    func restoreConfirmSwaps() async throws {
        let root = makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: root) }
        // The backup's db: a different container's data.
        let source = AppDependencies(databaseURL: root.appendingPathComponent("source.db", isDirectory: false))
        _ = try await seedVehicle(in: source, name: "RestoredAlpha")
        source.closeDatabase()
        let restoredDb = try Data(contentsOf: source.databaseURL)
        let zip = ZipFixtures.makeZip(entries: [
            ("manifest.json", ZipFixtures.manifestJson()),
            ("database/carcare.db", restoredDb),
        ])

        // The live side with its own vehicle.
        let live = AppDependencies(databaseURL: root.appendingPathComponent("live.db", isDirectory: false))
        _ = try await seedVehicle(in: live, name: "CurrentBeta")
        let model = BackupViewModel()

        model.startRestore(at: try writeFixture(zip, to: root))
        let presented = await waitUntil { model.showsRestoreDialog }
        #expect(presented)

        model.decideRestore(confirm: true, from: live)
        let settled = await waitUntil { model.resultLine != nil }
        #expect(settled)
        let fresh = try #require(live.successor)
        let vehicles = try await fresh.vehicleRepository.getAll()
        #expect(vehicles.map(\.name) == ["RestoredAlpha"])
        #expect(!model.restoreWorking)
        #expect(model.resultLine?.contains("backup_restore_result_success") == false)
    }
}
