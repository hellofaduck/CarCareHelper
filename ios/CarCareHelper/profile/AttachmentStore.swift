import Foundation

/// A document copied into app-private storage, ready to be registered in the
/// DB — the Swift mirror of Android's `SavedAttachment`
/// (ui/profile/AttachmentSaver.kt:10-14).
struct SavedAttachment: Equatable {
    /// Relative path within the app Documents dir, e.g.
    /// "attachments/doc-sts-front-1700000000000.jpg".
    let fileName: String
    let mimeType: String
}

/// Copies picked documents into `<Documents>/attachments/` — the counterpart
/// of Android's `FileAttachmentSaver` (ui/profile/AttachmentSaver.kt:37-77):
/// the stored name is `attachments/<prefix>-<epoch millis>.<extension>` and
/// the attachment row's `fileName` column keeps exactly that relative path
/// (the pinned storage convention — the absolute file lives at
/// `<Documents>/<fileName>`). A plain struct around FileManager, so tests run
/// it against a temporary documents root instead of the app's real one.
struct AttachmentStore {
    /// The app's Documents directory — the single root every relative
    /// attachment path resolves against (Android's `filesDir` counterpart).
    /// Exposed as a static so call sites and tests can name the real root.
    static var documentsRoot: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    /// The root this store instance writes into (the app default resolves to
    /// `documentsRoot`).
    private let root: URL

    init(documentsRoot: URL = AttachmentStore.documentsRoot) {
        root = documentsRoot
    }

    /// The absolute file URL of a stored relative path
    /// (`<Documents>/<fileName>`).
    func url(for fileName: String) -> URL {
        root.appendingPathComponent(fileName)
    }

    /// Writes `data` under `attachments/<prefix>-<epoch millis>.<ext>` (the
    /// attachments directory is created on demand, Android's `mkdirs`) and
    /// returns the registered pair; nil when the write fails — callers log
    /// the failure like Android's null-saver toast path.
    func save(
        data: Data,
        mime: String,
        prefix: String,
        now: Date = Date(),
    ) -> SavedAttachment? {
        do {
            try FileManager.default.createDirectory(
                at: root.appendingPathComponent("attachments", isDirectory: true),
                withIntermediateDirectories: true,
            )
            // Android: `System.currentTimeMillis()` — whole milliseconds
            // since the epoch; two saves in the same millisecond collide
            // there and here alike.
            let fileName =
                "attachments/\(prefix)-\(Int64(now.timeIntervalSince1970 * 1000))"
                + ".\(Self.extensionOf(mime))"
            try data.write(to: url(for: fileName))
            return SavedAttachment(fileName: fileName, mimeType: mime)
        } catch {
            return nil
        }
    }

    /// Removes an attachment file; false when there is none (Android
    /// `File.delete()` semantics — a missing file is not a crash).
    @discardableResult
    func remove(fileName: String) -> Bool {
        (try? FileManager.default.removeItem(at: url(for: fileName))) != nil
    }

    /// The extension for a mime type — the exact Android `extensionOf` map
    /// (AttachmentSaver.kt:63-71): the known types map to their canonical
    /// extensions, everything else to `bin`; the match is case-insensitive.
    static func extensionOf(_ mime: String) -> String {
        switch mime.lowercased() {
        case "image/jpeg": "jpg"
        case "image/png": "png"
        case "image/webp": "webp"
        case "image/heic", "image/heif": "heic"
        case "application/pdf": "pdf"
        default: "bin"
        }
    }
}
