import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import CarCareHelper

/// The attachment file store (`AttachmentStore`) run against a temporary
/// documents root — mirrors of the Android `FileAttachmentSaver` semantics
/// (ui/profile/AttachmentSaver.kt): relative
/// `attachments/<prefix>-<epoch millis>.<ext>` names, the extension map with
/// the `bin` fallback, `File.delete()`-style removal and a file/bytes round
/// trip (the temp-dir pattern of `BackupExportTests`).
struct AttachmentStoreTests {

    // MARK: - Fixtures

    private func makeTempRoot() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-attachment-tests-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        return root
    }

    // MARK: - Save round trip

    @Test("save writes <root>/attachments/<prefix>-<millis>.<ext> and returns the relative name")
    func saveRoundTrip() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = AttachmentStore(documentsRoot: root)

        // 2023-11-14T22:13:20.123Z — whole milliseconds, like Android's
        // System.currentTimeMillis().
        let saved = try #require(store.save(
            data: Data([0x01, 0x02, 0x03]),
            mime: "image/jpeg",
            prefix: "doc-sts-front",
            now: Date(timeIntervalSince1970: 1_700_000_000.123),
        ))

        #expect(saved.fileName == "attachments/doc-sts-front-1700000000123.jpg")
        #expect(saved.mimeType == "image/jpeg")
        let written = try Data(contentsOf: store.url(for: saved.fileName))
        #expect(written == Data([0x01, 0x02, 0x03]))
    }

    @Test("save creates the attachments directory on demand")
    func saveCreatesDirectory() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = AttachmentStore(documentsRoot: root)
        let saved = try #require(store.save(
            data: Data([0x0A]),
            mime: "application/pdf",
            prefix: "report",
            now: Date(timeIntervalSince1970: 0),
        ))
        #expect(saved.fileName == "attachments/report-0.pdf")
        #expect(FileManager.default.fileExists(atPath: store.url(for: saved.fileName).path))
    }

    // MARK: - Extension map (Android extensionOf)

    @Test(
        "the extension map mirrors Android extensionOf with the bin fallback",
        arguments: zip(
            [
                "image/jpeg",
                "image/png",
                "image/webp",
                "image/heic",
                "image/heif",
                "application/pdf",
                "text/plain",
                "application/octet-stream",
                "",
            ],
            ["jpg", "png", "webp", "heic", "heic", "pdf", "bin", "bin", "bin"],
        ),
    )
    func extensionMap(mime: String, expectedExtension: String) {
        #expect(AttachmentStore.extensionOf(mime) == expectedExtension)
    }

    @Test("the extension match is case-insensitive (Android lowercases first)")
    func extensionCaseInsensitive() {
        #expect(AttachmentStore.extensionOf("IMAGE/HEIC") == "heic")
        #expect(AttachmentStore.extensionOf("Application/PDF") == "pdf")
    }

    // MARK: - Remove (Android File.delete semantics)

    @Test("remove deletes an existing file and reports missing ones as false")
    func removeSemantics() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = AttachmentStore(documentsRoot: root)
        let saved = try #require(store.save(
            data: Data([0x09]),
            mime: "image/png",
            prefix: "doc-sts-back",
            now: Date(timeIntervalSince1970: 42),
        ))
        #expect(FileManager.default.fileExists(atPath: store.url(for: saved.fileName).path))

        #expect(store.remove(fileName: saved.fileName))
        #expect(!FileManager.default.fileExists(atPath: store.url(for: saved.fileName).path))
        // A missing file reports false instead of crashing (File.delete()).
        #expect(!store.remove(fileName: saved.fileName))
    }

    // MARK: - The app root (the pinned storage convention)

    @Test("documentsRoot names the app's Documents directory")
    func appDocumentsRoot() {
        #expect(AttachmentStore.documentsRoot.lastPathComponent == "Documents")
    }
}

/// The thumbnail decode gate (`AttachmentThumbs`) — Android
/// `AttachmentThumb`/`decodeScaledBitmap` semantics (ui/profile/AttachmentUi.kt):
/// non-image mimes never decode; undecodable image data yields nil; a real
/// image decodes bounded to the max dimension.
struct AttachmentThumbTests {

    // MARK: - Fixtures

    private func makeTempRoot() -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-thumb-tests-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        return root
    }

    /// Encodes a solid `width x height` PNG through ImageIO — the same
    /// encoder the decoder reads back.
    private func writePNG(width: Int, height: Int, to url: URL) throws {
        let context = try #require(CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue,
        ))
        context.setFillColor(CGColor(red: 1, green: 0, blue: 0, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let image = try #require(context.makeImage())
        let data = NSMutableData()
        let destination = try #require(CGImageDestinationCreateWithData(
            data,
            UTType.png.identifier as CFString,
            1,
            nil,
        ))
        CGImageDestinationAddImage(destination, image, nil)
        #expect(CGImageDestinationFinalize(destination))
        try Data(data as Data).write(to: url)
    }

    // MARK: - The mime gate (Android isImage)

    @Test("a non-image mime returns nil without decoding")
    func nonImageMime() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("report.bin")
        try Data([0x25, 0x50, 0x44, 0x46]).write(to: url) // "%PDF" bytes
        #expect(AttachmentThumbs.thumbnail(mimeType: "application/pdf", fileURL: url) == nil)
        #expect(AttachmentThumbs.thumbnail(mimeType: "application/octet-stream", fileURL: url) == nil)
        #expect(AttachmentThumbs.thumbnail(mimeType: "", fileURL: url) == nil)
    }

    // MARK: - Undecodable image data (Android decodeScaledBitmap null)

    @Test("image-mime data that will not decode yields nil")
    func undecodableImage() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("broken.jpg")
        try Data(repeating: 0xFF, count: 64).write(to: url)
        #expect(AttachmentThumbs.thumbnail(mimeType: "image/jpeg", fileURL: url) == nil)
    }

    @Test("a missing file yields nil instead of crashing")
    func missingFile() {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("attachments/absent.png")
        #expect(AttachmentThumbs.thumbnail(mimeType: "image/png", fileURL: url) == nil)
    }

    // MARK: - The happy path

    @Test("a real image decodes, unscaled below the cap")
    func decodesSmallImage() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("photo.png")
        try writePNG(width: 64, height: 32, to: url)
        let thumb = try #require(AttachmentThumbs.thumbnail(mimeType: "image/png", fileURL: url))
        #expect(thumb.width == 64)
        #expect(thumb.height == 32)
    }

    @Test("an oversized image downsamples to the max pixel size")
    func downsamplesOversizedImage() throws {
        let root = makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("huge.png")
        try writePNG(width: 2_048, height: 1_024, to: url)
        let thumb = try #require(AttachmentThumbs.thumbnail(mimeType: "image/png", fileURL: url))
        #expect(max(thumb.width, thumb.height) <= AttachmentThumbs.maxDimensionPx)
    }
}
