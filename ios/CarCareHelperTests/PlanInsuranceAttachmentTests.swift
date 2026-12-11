import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The insurance policy attachments end to end against an isolated
/// temporary database + temporary attachment root — the PlanInsuranceTests
/// temp-DB pattern extended with a redirected `AttachmentStore`. Covers the
/// Android `PlanViewModel` parity trio: attachInsuranceFile
/// (PlanViewModel.kt:326-351), the per-open-id observation
/// (PlanViewModel.kt:147-153) and deleteInsurance — the iOS improvement
/// that removes the attachment FILES along with their rows
/// (PlanViewModel.kt:354-359 drops the rows only, orphaning the files).
@MainActor
struct PlanInsuranceAttachmentTests {

    // MARK: - Fixtures

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-ins-attach-tests-\(UUID().uuidString)", isDirectory: true)
    }

    /// The temp-rooted stack: database, attachment storage, model. The
    /// ephemeral model is never `start()`ed — the attachment APIs do not
    /// need the tab streams (the sheet uses them the same way).
    private func makeModel() -> (
        AppDependencies,
        PlanViewModel,
        URL,
    ) {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        let dependencies = AppDependencies(databaseURL: dbURL)
        let model = PlanViewModel(
            dependencies: dependencies,
            selection: SelectionStoreFixtures.ephemeral(),
            attachmentStore: AttachmentStore(documentsRoot: root),
        )
        return (dependencies, model, root)
    }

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

    private func seedVehicle(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: name,
                make: "Toyota",
                model: "Camry",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            )
        )
        return id.int64Value
    }

    private func seedInsurance(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        insurer: String,
    ) async throws -> Int64 {
        let id = try await dependencies.insuranceRepository.save(
            params: InsuranceParams(
                id: 0,
                vehicleId: vehicleId,
                type: .osago,
                customTypeLabel: nil,
                insurer: insurer,
                policyNumber: nil,
                startEpochDay: nil,
                endEpochDay: 20_100,
                cost: nil,
                notes: nil,
            )
        )
        return id.int64Value
    }

    /// The absolute path a stored relative attachment path resolves to
    /// (the same `<Documents>/<fileName>` convention AttachmentStore pins).
    private func storedPath(_ root: URL, _ fileName: String) -> String {
        root.appendingPathComponent(fileName).path
    }

    /// Polls a repository read until it answers `count` rows — the read is
    /// a suspend call, so this is an async loop, not the sync `waitUntil`.
    private func waitForRowCount(
        of dependencies: AppDependencies,
        insuranceId: Int64,
        count: Int,
    ) async -> Bool {
        let step: UInt64 = 10_000_000 // 10 ms
        var elapsed: UInt64 = 0
        while true {
            let rows = try? await dependencies.attachmentRepository.getFor(
                ownerType: .insurance,
                ownerId: insuranceId,
            )
            if rows?.count == count { return true }
            if elapsed >= 2_000_000_000 { return false }
            try? await Task.sleep(nanoseconds: step)
            elapsed += step
        }
    }

    /// Polls the full policy table until it answers empty — a suspend call,
    /// so an async loop like `waitForRowCount`.
    private func waitForPoliciesEmpty(_ dependencies: AppDependencies) async -> Bool {
        let step: UInt64 = 10_000_000 // 10 ms
        var elapsed: UInt64 = 0
        while true {
            let all = try? await dependencies.insuranceRepository.getAll()
            if all?.isEmpty == true { return true }
            if elapsed >= 2_000_000_000 { return false }
            try? await Task.sleep(nanoseconds: step)
            elapsed += step
        }
    }

    // MARK: - attachInsuranceFile (Android PlanViewModel.kt:326-351)

    @Test("attach writes the file under the insurance-<id> prefix and registers an INSURANCE row")
    func attachWritesFileAndRow() async throws {
        let (dependencies, model, root) = makeModel()
        defer { model.stop() }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let insuranceId = try await seedInsurance(in: dependencies, vehicleId: vehicleId, insurer: "Ingosstrakh")

        // The observation must be live BEFORE the attach — the stream is
        // the sheet's only source of the new row (Android: the dialog's
        // flatMapLatest delivers the repository insert).
        model.observeInsuranceAttachments(insuranceId: insuranceId)
        let payload = Data("fake png bytes".utf8)
        model.attachInsuranceFile(data: payload, mime: "image/png", insuranceId: insuranceId)

        let delivered = await waitUntil { model.insuranceAttachments.count == 1 }
        #expect(delivered)
        let attachment = try #require(model.insuranceAttachments.first)

        // The pinned storage convention: attachments/insurance-<id>-<millis>.png
        // (Android `insuranceAttachmentPrefix`, AttachmentSaver.kt:82-83).
        #expect(attachment.fileName.hasPrefix("attachments/insurance-\(insuranceId)-"))
        #expect(attachment.fileName.hasSuffix(".png"))
        #expect(attachment.mimeType == "image/png")

        // The file exists at <root>/<fileName>.
        #expect(FileManager.default.fileExists(atPath: storedPath(root, attachment.fileName)))

        // The row: owner INSURANCE, this policy, today's epoch day (Android
        // LocalDate.now().toEpochDay()).
        let rows = try await dependencies.attachmentRepository.getFor(
            ownerType: .insurance,
            ownerId: insuranceId,
        )
        #expect(rows.count == 1)
        let row = try #require(rows.first)
        #expect(row.ownerType == AttachmentOwnerType.insurance)
        #expect(row.ownerId == insuranceId)
        #expect(row.fileName == attachment.fileName)
        #expect(row.createdAtEpochDay == PartsLogic.todayEpochDay())
        #expect(model.attachmentURL(attachment.fileName).path == storedPath(root, attachment.fileName))
    }

    @Test("a nil-data or untypeable pick degrades to a log line, no row")
    func attachWithoutDataWritesNothing() async throws {
        let (dependencies, model, root) = makeModel()
        defer { model.stop() }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let insuranceId = try await seedInsurance(in: dependencies, vehicleId: vehicleId, insurer: "Ingosstrakh")
        model.observeInsuranceAttachments(insuranceId: insuranceId)

        // Android's null-saver path (runCatching → null → toast); the iOS
        // model logs instead. Nothing lands in storage or the DB.
        model.attachInsuranceFile(data: nil, mime: "image/png", insuranceId: insuranceId)

        try await Task.sleep(nanoseconds: 200_000_000)
        #expect(model.insuranceAttachments.isEmpty)
        let rows = try await dependencies.attachmentRepository.getFor(
            ownerType: .insurance,
            ownerId: insuranceId,
        )
        #expect(rows.isEmpty)
        let attachmentsDir = root.appendingPathComponent("attachments", isDirectory: true)
        #expect(!FileManager.default.fileExists(atPath: attachmentsDir.path))
    }

    // MARK: - The per-open-id observation (Android PlanViewModel.kt:147-153)

    @Test("the observation delivers only the open policy's rows, and closing clears")
    func observationFollowsTheOpenPolicy() async throws {
        let (dependencies, model, _) = makeModel()
        defer { model.stop() }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let firstId = try await seedInsurance(in: dependencies, vehicleId: vehicleId, insurer: "First")
        let secondId = try await seedInsurance(in: dependencies, vehicleId: vehicleId, insurer: "Second")

        // Both policies hold a file before any observation starts.
        model.attachInsuranceFile(data: Data("first pdf".utf8), mime: "application/pdf", insuranceId: firstId)
        model.attachInsuranceFile(data: Data("second pdf".utf8), mime: "application/pdf", insuranceId: secondId)
        let firstRegistered = await waitForRowCount(of: dependencies, insuranceId: firstId, count: 1)
        #expect(firstRegistered)
        let secondRegistered = await waitForRowCount(of: dependencies, insuranceId: secondId, count: 1)
        #expect(secondRegistered)

        // Opening the FIRST policy delivers exactly its own row.
        model.observeInsuranceAttachments(insuranceId: firstId)
        let firstDelivered = await waitUntil {
            model.insuranceAttachments.count == 1
                && model.insuranceAttachments[0].fileName.contains("attachments/insurance-\(firstId)-")
        }
        #expect(firstDelivered)

        // Switching to the SECOND drops the stale snapshot synchronously
        // (Android flatMapLatest: the previous flow is cancelled, the state
        // never shows the closed policy's rows) and then delivers B's row.
        model.observeInsuranceAttachments(insuranceId: secondId)
        #expect(model.insuranceAttachments.isEmpty)
        let secondDelivered = await waitUntil {
            model.insuranceAttachments.count == 1
                && model.insuranceAttachments[0].fileName.contains("attachments/insurance-\(secondId)-")
        }
        #expect(secondDelivered)

        // Closing the sheet clears and cancels — nothing lingers.
        model.observeInsuranceAttachments(insuranceId: nil)
        #expect(model.insuranceAttachments.isEmpty)
    }

    // MARK: - deleteInsurance, the orphan-file improvement
    // (Android PlanViewModel.kt:354-359 drops the ROWS only)

    @Test("delete removes the rows AND the files plus the policy itself")
    func deleteRemovesRowsFilesAndPolicy() async throws {
        let (dependencies, model, root) = makeModel()
        defer { model.stop() }
        let vehicleId = try await seedVehicle(in: dependencies, name: "Daily")
        let insuranceId = try await seedInsurance(in: dependencies, vehicleId: vehicleId, insurer: "Ingosstrakh")
        model.observeInsuranceAttachments(insuranceId: insuranceId)

        // One image + one document — both routes the dialog offers.
        model.attachInsuranceFile(data: Data("photo".utf8), mime: "image/png", insuranceId: insuranceId)
        model.attachInsuranceFile(data: Data("%PDF-1.4".utf8), mime: "application/pdf", insuranceId: insuranceId)
        let delivered = await waitUntil { model.insuranceAttachments.count == 2 }
        #expect(delivered)
        let fileNames = model.insuranceAttachments.map(\.fileName)
        #expect(fileNames.count == 2)
        for fileName in fileNames {
            #expect(FileManager.default.fileExists(atPath: storedPath(root, fileName)))
        }

        model.deleteInsurance(id: insuranceId)
        // The Task order is files → rows → policy: once the attachment rows
        // answer empty the file removals have already happened, and once
        // getAll() answers empty the policy row is gone too.
        let rowsGone = await waitForRowCount(of: dependencies, insuranceId: insuranceId, count: 0)
        #expect(rowsGone)
        let policyGone = await waitForPoliciesEmpty(dependencies)
        #expect(policyGone)

        // The improvement: no rows AND no files left behind (Android
        // orphans the files in app-private storage).
        let rows = try await dependencies.attachmentRepository.getFor(
            ownerType: .insurance,
            ownerId: insuranceId,
        )
        #expect(rows.isEmpty)
        for fileName in fileNames {
            #expect(!FileManager.default.fileExists(atPath: storedPath(root, fileName)))
        }
    }
}
