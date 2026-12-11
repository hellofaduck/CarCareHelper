import Foundation
import Shared
import Testing
@testable import CarCareHelper

/// The tap-time viewer state (`AttachmentViewerState.presented`) — the pure
/// half of the QuickLook viewer. The representable itself is a thin UIKit
/// wrapper (no UIKit integration tests here, per the feature brief): what is
/// testable is the url + title resolution from an attachment row through
/// `AttachmentStore.url(for:)` (the temp-root pattern of
/// `AttachmentStoreTests`) and the missing-file degradation — nil, never a
/// crash. iOS-first improvement: there is no Android counterpart to mirror
/// (ui/profile/AttachmentUi.kt has no click path yet).
struct AttachmentViewerStateTests {

    // MARK: - Fixtures

    private func makeTempRoot() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-viewer-tests-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        return root
    }

    private func attachment(
        id: Int64 = 1,
        ownerType: AttachmentOwnerType = .stsFront,
        fileName: String,
        mimeType: String = "image/jpeg",
    ) -> AttachmentEntity {
        AttachmentEntity(
            id: id,
            ownerType: ownerType,
            ownerId: 7,
            fileName: fileName,
            mimeType: mimeType,
            createdAtEpochDay: 20_000,
        )
    }

    // MARK: - The happy path

    @Test("an existing file resolves to the store URL with the bare file name as title")
    func stateForExistingFile() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = AttachmentStore(documentsRoot: root)
        let saved = try #require(store.save(
            data: Data([0x01]),
            mime: "image/jpeg",
            prefix: "doc-sts-front",
            now: Date(timeIntervalSince1970: 1_700_000_000),
        ))
        let row = attachment(fileName: saved.fileName)

        let state = try #require(AttachmentViewerState.presented(
            for: row,
            fileURL: store.url(for: row.fileName),
        ))

        #expect(state.fileURL == store.url(for: saved.fileName))
        #expect(state.fileURL == root.appendingPathComponent(saved.fileName))
        #expect(state.title == "doc-sts-front-1700000000000.jpg")
        // Identity for fullScreenCover(item:) — one row is one file URL.
        #expect(state.id == state.fileURL)
    }

    // MARK: - The mime spectrum (the viewer loads the ORIGINAL file)

    @Test("non-image rows build a state too — title is the last path component")
    func nonImageState() throws {
        let row = attachment(
            ownerType: .vehicle,
            fileName: "attachments/report-42.pdf",
            mimeType: "application/pdf",
        )
        let state = try #require(AttachmentViewerState.presented(
            for: row,
            fileURL: URL(fileURLWithPath: "/tmp/attachments/report-42.pdf"),
            fileExists: { _ in true },
        ))
        #expect(state.title == "report-42.pdf")
    }

    // MARK: - Missing-file degradation (Android File.delete semantics)

    @Test("a file missing on disk degrades to nil instead of a viewer")
    func missingFileDegradesToNil() {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = AttachmentStore(documentsRoot: root)
        let row = attachment(fileName: "attachments/doc-sts-back-123.jpg")

        #expect(AttachmentViewerState.presented(
            for: row,
            fileURL: store.url(for: row.fileName),
        ) == nil)
    }

    @Test("the existence check is injectable and alone decides presentation")
    func injectedGate() throws {
        let row = attachment(fileName: "attachments/x.bin", mimeType: "application/octet-stream")
        let url = URL(fileURLWithPath: "/unused/attachments/x.bin")

        let forced = try #require(AttachmentViewerState.presented(
            for: row,
            fileURL: url,
            fileExists: { _ in true },
        ))
        #expect(forced.fileURL == url)
        #expect(forced.title == "x.bin")

        #expect(AttachmentViewerState.presented(
            for: row,
            fileURL: url,
            fileExists: { _ in false },
        ) == nil)
    }
}
