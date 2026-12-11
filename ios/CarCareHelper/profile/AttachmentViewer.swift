import QuickLook
import Shared
import SwiftUI
import UIKit

/// The tap-to-view state of one attachment — the payload the profile
/// form's documents-section thumbnails hand to the full-screen QuickLook
/// viewer. This is an iOS-FIRST improvement: Android's `AttachmentThumb`
/// (ui/profile/AttachmentUi.kt:59-94) is the same static preview with NO
/// click handler, so there is no Android behavior to mirror — the
/// Android-side viewer goes on the project backlog instead. A plain value
/// struct so the tap-time gate (`presented`) is testable without a view.
struct AttachmentViewerState: Equatable, Identifiable {
    /// The absolute file URL — resolved by the caller through the same
    /// `AttachmentStore.url(for:)` delegation the thumbnails use
    /// (`ProfileViewModel.attachmentURL`), so a redirected store keeps rows
    /// and files consistent. The viewer loads the ORIGINAL file, never the
    /// 512 px thumbnail.
    let fileURL: URL
    /// What QuickLook shows as the preview title — the bare file name, the
    /// same text the non-image thumbnail fallback renders. Data, not a
    /// catalog key (the verbatim-Text trap), and likewise never localized.
    let title: String

    /// Identity for `fullScreenCover(item:)` — one attachment row is one
    /// file URL.
    var id: URL { fileURL }

    /// The tap-time decision: present the viewer, or degrade to nil when
    /// the file has vanished from disk (deleted externally — the DB row
    /// still exists until a vehicle delete walks it away). Nil means "no
    /// viewer": the caller logs and ignores the tap instead of crashing
    /// (Android `File.delete()` semantics — a missing file is not fatal).
    /// `fileExists` is injectable so tests pin the decision without
    /// touching the real file system.
    static func presented(
        for attachment: AttachmentEntity,
        fileURL: URL,
        fileExists: (String) -> Bool = { FileManager.default.fileExists(atPath: $0) },
    ) -> AttachmentViewerState? {
        guard fileExists(fileURL.path) else { return nil }
        return AttachmentViewerState(
            fileURL: fileURL,
            title: (attachment.fileName as NSString).lastPathComponent,
        )
    }
}

/// The full-screen attachment viewer — a `UIViewControllerRepresentable`
/// over `QLPreviewController` (the system preview: images with zoom, PDFs,
/// and a Share affordance for unknown types — one wrapper covers the whole
/// mime spectrum the store can hold, from the СТС photos to the generic
/// `bin` files that need viewing the MOST).
///
/// SHIPPED PRESENTATION: a SwiftUI `.fullScreenCover` hosting this
/// representable — the codebase's established self-owned presentation
/// (TimelineTabView stats, ServicesTabView history), no UIKit presenter
/// hunting. One caveat is engineered around, not discovered at runtime:
/// the bare `QLPreviewController` supplies its Done button only when IT is
/// the presented modal — as an embedded child inside SwiftUI hosting it
/// shows no title and no buttons, and its internal dismissal does nothing
/// to the cover (the documented SwiftUI embedding gap,
/// nilcoalescing.com/blog/PreviewFilesWithQuickLookInSwiftUI). So the
/// controller is embedded in a `UINavigationController` that carries OUR
/// OWN Done bar button wired to flip the cover's item binding: dismissal is
/// fully under SwiftUI's control and version-independent, while the nav
/// embed restores the native title + Share chrome. The single-item data
/// source keeps the whole wrapper one screen thin.
struct AttachmentViewer: UIViewControllerRepresentable {
    /// The one attachment to preview — fixed per presentation; a different
    /// attachment dismisses (Done) and re-presents fresh.
    let state: AttachmentViewerState
    /// Sets the cover's item binding to nil — the Done button's target.
    let onDone: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(state: state, onDone: onDone)
    }

    func makeUIViewController(context: Context) -> UINavigationController {
        let previewController = QLPreviewController()
        // The data source is pinned BEFORE the view loads — QL queries it
        // during the first layout pass.
        previewController.dataSource = context.coordinator
        // QL only auto-adds Done when it presents itself modally; as an
        // embedded child it never will. Our own button dismisses through
        // SwiftUI (see the type comment).
        previewController.navigationItem.leftBarButtonItem = UIBarButtonItem(
            barButtonSystemItem: .done,
            target: context.coordinator,
            action: #selector(Coordinator.doneTapped),
        )
        return UINavigationController(rootViewController: previewController)
    }

    /// Nothing to update — the cover content exists for exactly one state
    /// (see `AttachmentViewerState.id`); body re-evaluations rebuild the
    /// representable with the same value.
    func updateUIViewController(_ uiViewController: UINavigationController, context: Context) {}

    /// The data source + the Done relay in one object — the single preview
    /// item is captured at presentation time behind immutable `let`s.
    @MainActor
    final class Coordinator: NSObject, QLPreviewControllerDataSource {
        private let item: AttachmentPreviewItem
        private let onDone: () -> Void

        init(state: AttachmentViewerState, onDone: @escaping () -> Void) {
            item = AttachmentPreviewItem(state: state)
            self.onDone = onDone
            super.init()
        }

        /// ONE item — the tapped file (the viewer opens per tap, not as a
        /// browse-all list).
        func numberOfPreviewItems(in controller: QLPreviewController) -> Int { 1 }

        func previewController(
            _ controller: QLPreviewController,
            previewItemAt index: Int,
        ) -> QLPreviewItem {
            item
        }

        /// Our Done bar button — flips the cover's binding through the
        /// caller's closure. Target-action delivers on the main thread.
        @objc func doneTapped() {
            onDone()
        }
    }
}

/// The file as a QuickLook item — `QLPreviewItem` needs an `NSObject`; the
/// title comes from the state (the file name) rather than the URL's own
/// rendering, so the preview header matches what the thumbnails show.
private final class AttachmentPreviewItem: NSObject, QLPreviewItem {
    private let fileURL: URL
    private let title: String

    init(state: AttachmentViewerState) {
        fileURL = state.fileURL
        title = state.title
    }

    var previewItemURL: URL? { fileURL }

    var previewItemTitle: String? { title }
}
