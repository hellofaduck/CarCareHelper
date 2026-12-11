import ImageIO
import os
import PhotosUI
import SwiftUI
import Shared

/// Editable state of the vehicle profile form — the Swift mirror of Android's
/// `ProfileFormState` (ui/profile/ProfileFormState.kt): pre-filled from the
/// vehicle being edited, validated by `validatedInput()`. Save/cancel live in
/// the hosting sheet's toolbar, not in the form itself. Kept a plain struct
/// (no SwiftUI state machinery) so the validation is testable without a view.
struct VehicleProfileFormState {
    var name: String
    var make: String
    var model: String
    var yearText: String
    var vin: String
    var stsNumber: String
    var makeError = false
    var modelError = false
    var yearError = false

    /// Seeds from the car being edited (Android `ProfileFormState(initial)`).
    /// Seeded ONCE per vehicle — the hosting sheet captures the entity at
    /// presentation and never re-seeds on later emissions, the same semantics
    /// as Android's `remember(vehicle.id)`.
    init(vehicle: VehicleEntity) {
        name = vehicle.name
        make = vehicle.make
        model = vehicle.model
        // Boxed KotlinInt? unwrapped through a local — optional chaining off a
        // boxed optional stalls the Swift 6.3 type-checker (established).
        let boxedYear = vehicle.year
        yearText = boxedYear.map { String($0.intValue) } ?? ""
        vin = vehicle.vin ?? ""
        stsNumber = vehicle.stsNumber ?? ""
    }

    /// The blank state of CREATE mode (Android's AddVehicleDialog opens the
    /// same all-empty fields): every text starts empty, no error flags up.
    /// The same `validatedInput()` rules apply — make and model start
    /// invalid, which is exactly what keeps an empty form from saving.
    init() {
        name = ""
        make = ""
        model = ""
        yearText = ""
        vin = ""
        stsNumber = ""
    }

    /// The validated form input, or nil while invalid — every error flag is
    /// raised so all faulty fields show their captions at once (Android
    /// `validate()`): make and model are required; the name, year, VIN and
    /// СТС number are optional (a car without a name is shown as "make
    /// model"). The year is optional but must parse when present; the texts
    /// save trimmed, the optional ones blank-free or nil.
    mutating func validatedInput() -> VehicleFormInput? {
        let trimmedYear = yearText.trimmingCharacters(in: .whitespacesAndNewlines)
        // Kotlin `toIntOrNull` on the trimmed text: Int32 is the Kotlin Int
        // width, and the parse refuses junk and out-of-range input alike.
        let year = Int32(trimmedYear)
        makeError = make.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        modelError = model.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        yearError = !trimmedYear.isEmpty && year == nil
        if makeError || modelError || yearError { return nil }
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedMake = make.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedModel = model.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedVin = vin.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSts = stsNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        return VehicleFormInput(
            name: trimmedName,
            make: trimmedMake,
            model: trimmedModel,
            year: year,
            vin: trimmedVin.isEmpty ? nil : trimmedVin,
            stsNumber: trimmedSts.isEmpty ? nil : trimmedSts,
        )
    }
}

/// The vehicle's editable card — the iOS counterpart of Android's
/// `ProfileScreen` + `VehicleProfileForm` (ui/profile), presented as a sheet
/// from the pencil beside the Timeline vehicle chip — AND the CREATE form of
/// the header's add flow (Android's AddVehicleDialog reshaped into the same
/// sheet): one field set, one validation, two modes. Make and model are
/// required; the name, year, VIN and СТС number are optional. Save validates
/// through `VehicleProfileFormState` and writes through the shared
/// `ProfileViewModel` (Android's ProfileScreen uses the same view model as
/// the stats screen); Cancel closes without writing. Between the fields and
/// the danger zone sits the СТС documents section (Android
/// ProfileScreen.kt:229-308): two photo slots with attach/replace actions and
/// the pre-two-sided generic attachments as a thumbnail row — NO per-row
/// deletion here, mirroring Android (only the danger zone deletes anything).
/// The bottom of the form carries the profile's lower-half danger action —
/// the red «Delete car» with its everything-goes confirm (Android
/// ProfileContent's trailing TextButton + DeleteConfirmDialog). CREATE mode
/// (Android AddVehicleDialog) drops the documents and danger sections —
/// there is nothing to attach to or delete yet — retitles to
/// «Add vehicle» (the shared `action_add_vehicle` key) and, on save,
/// inserts through `ProfileViewModel.createVehicle` and hands the new id to
/// the caller so the Timeline can select the car (Android AppShell.kt:99-103).
struct VehicleProfileFormView: View {
    /// The car being edited — captured at presentation time from the
    /// Timeline's own selection (no second selection store). Nil in CREATE
    /// mode: the mode discriminator itself.
    private let vehicle: VehicleEntity?
    /// CREATE mode only: delivers the inserted row's id to the caller (the
    /// Timeline header selects the car through the shared store, Android
    /// AppShell.kt:102). Nil in edit mode.
    private let onCreated: ((Int64) -> Void)?
    @State private var model: ProfileViewModel
    @State private var form: VehicleProfileFormState
    /// Android ProfileScreen's `confirmingDelete` flag.
    @State private var confirmingDelete = false
    /// The attachment whose full-screen QuickLook viewer is up — nil closes
    /// the cover (the presentation design lives on `AttachmentViewer`).
    @State private var viewerState: AttachmentViewerState?
    /// The photo just picked for the СТС front/back sides. Android reuses ONE
    /// launcher and remembers `pendingStsSide` across the pick
    /// (ProfileScreen.kt:84-94); SwiftUI has no per-launcher equivalent for
    /// two trigger sites, so each side carries its own picker item and the
    /// side follows from the binding that changed (the observable behavior is
    /// the same: pick → `attachStsPhoto` for that side).
    @State private var pendingFrontPhoto: PhotosPickerItem?
    @State private var pendingBackPhoto: PhotosPickerItem?
    @Environment(\.dismiss) private var dismiss

    /// EDIT mode — the pencil beside the Timeline vehicle chip.
    init(dependencies: AppDependencies, vehicle: VehicleEntity) {
        self.vehicle = vehicle
        self.onCreated = nil
        _model = State(initialValue: ProfileViewModel(dependencies: dependencies, vehicleId: vehicle.id))
        _form = State(initialValue: VehicleProfileFormState(vehicle: vehicle))
    }

    /// CREATE mode — the plus beside the vehicle picker (Android's
    /// AddVehicleDialog). The view model is built with the id placeholder 0
    /// and NEVER started: create mode runs no vehicle-dependent
    /// subscriptions (nothing to observe for a car that does not exist yet).
    init(dependencies: AppDependencies, onCreated: @escaping (Int64) -> Void) {
        self.vehicle = nil
        self.onCreated = onCreated
        _model = State(initialValue: ProfileViewModel(dependencies: dependencies, vehicleId: 0))
        _form = State(initialValue: VehicleProfileFormState())
    }

    /// True when the sheet inserts a new car instead of editing one.
    private var isCreateMode: Bool { vehicle == nil }

    var body: some View {
        NavigationStack {
            Form {
                fieldsSection
                // CREATE mode carries only the fields (Android's
                // AddVehicleDialog): no documents to attach and no danger
                // zone — nothing to delete before the car exists.
                if !isCreateMode {
                    documentsSection
                    dangerZoneSection
                }
            }
            // Both literal keys resolve through LocalizedStringKey (the
            // verbatim-Text trap): create mode borrows the action label
            // «Add vehicle» as its title, edit keeps the profile title.
            .navigationTitle(isCreateMode ? Text("action_add_vehicle") : Text("profile_screen_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    // Android TopAppBar's leading Cancel.
                    Button("action_cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    // Android TopAppBar's trailing Save.
                    Button("action_save", action: save)
                }
            }
            // Create mode never starts the view model — no subscriptions to
            // stop either (the id-0 placeholder model stays inert).
            .onAppear { if !isCreateMode { model.start() } }
            .onDisappear { if !isCreateMode { model.stop() } }
            .onChange(of: pendingFrontPhoto) { _, item in
                consumePickedPhoto(item, side: .stsFront)
            }
            .onChange(of: pendingBackPhoto) { _, item in
                consumePickedPhoto(item, side: .stsBack)
            }
            .fullScreenCover(item: $viewerState) { state in
                // Done nils the item — SwiftUI owns the dismissal
                // (AttachmentViewer's type comment explains the route).
                AttachmentViewer(state: state) { viewerState = nil }
            }
            .alert(
                Text("delete_confirm_title"),
                isPresented: $confirmingDelete,
                presenting: vehicle,
            ) { vehicle in
                // Android ProfileScreen.kt:122-137 — the confirm dialog
                // closes, the deletion fires, the profile dialog closes; the
                // Timeline header then falls back to the first car left.
                Button("action_delete", role: .destructive) {
                    confirmingDelete = false
                    model.deleteVehicle(vehicle)
                    dismiss()
                }
                Button("action_cancel", role: .cancel) { confirmingDelete = false }
            } message: { vehicle in
                Text(verbatim: PartsFormatters.format(
                    "vehicle_delete_confirm_text",
                    vehicle.displayName,
                    model.operationsCount,
                ))
            }
        }
    }

    /// Android ProfileScreen.kt:88-94: the pick hands the loaded data to
    /// `attachStsPhoto` for the side whose picker fired. The item resets
    /// first so picking the SAME photo twice still fires the change.
    private func consumePickedPhoto(_ item: PhotosPickerItem?, side: AttachmentOwnerType) {
        guard let item else { return }
        if side == .stsFront {
            pendingFrontPhoto = nil
        } else {
            pendingBackPhoto = nil
        }
        Task {
            let data = try? await item.loadTransferable(type: Data.self)
            // Android leaves the type to the content resolver; a picker item
            // reports UTTypes — a nil mime falls back in the view model.
            let mime = item.supportedContentTypes.first?.preferredMIMEType
            model.attachStsPhoto(side: side, data: data, mime: mime)
        }
    }

    /// The СТС documents card (Android `DocumentsSection`,
    /// ProfileScreen.kt:229-273): front/back photo slots, then the pre-STS
    /// generic files when any exist. Android offers no per-attachment
    /// deletion in this section, and neither does this one. Every thumbnail
    /// is tappable and opens the full-screen QuickLook viewer
    /// (AttachmentViewer — an iOS-first improvement; Android's thumbs stay
    /// static until its viewer lands on the backlog).
    private var documentsSection: some View {
        Section {
            stsSideRow(label: "profile_sts_front", photo: model.stsFront, side: .stsFront)
            stsSideRow(label: "profile_sts_back", photo: model.stsBack, side: .stsBack)
            if !model.otherAttachments.isEmpty {
                otherFilesRow
            }
        } header: {
            sectionHeader("vehicle_section_documents")
        }
    }

    /// One СТС side (Android `StsSideRow`, ProfileScreen.kt:276-306): the
    /// latest photo's thumbnail + the label + the attach/replace action. The
    /// wording switches to «Replace» once a photo exists, but the underlying
    /// write stays add-only (see the view model) — Android behaves the same.
    /// Unlike Android, the thumbnail is TAPPABLE and opens the full-screen
    /// QuickLook viewer (AttachmentViewer — an iOS-first improvement; the
    /// Android-side viewer is on the backlog).
    private func stsSideRow(
        label: LocalizedStringKey,
        photo: AttachmentEntity?,
        side: AttachmentOwnerType,
    ) -> some View {
        HStack(spacing: 12) {
            if let photo {
                Button {
                    openAttachment(photo)
                } label: {
                    AttachmentThumbView(
                        attachment: photo,
                        fileURL: model.attachmentURL(photo.fileName),
                    )
                    .frame(width: Self.thumbSide, height: Self.thumbSide)
                    .contentShape(Rectangle())
                }
                // Plain keeps the 72 pt slot itself the tap target — no
                // row-wide button, no tint over the image (the borderless
                // trick of the neighboring PhotosPicker).
                .buttonStyle(.plain)
                .accessibilityLabel(Text(verbatim: (photo.fileName as NSString).lastPathComponent))
            }
            Text(label)
            Spacer(minLength: 12)
            PhotosPicker(
                selection: side == .stsFront ? $pendingFrontPhoto : $pendingBackPhoto,
                matching: .images,
            ) {
                // LocalizedStringKey explicitly — Text(String) renders
                // verbatim (the verbatim-Text trap).
                Text(photo == nil
                    ? LocalizedStringKey("profile_sts_attach")
                    : LocalizedStringKey("profile_sts_replace"))
            }
            // Borderless keeps a stray row tap from opening the picker
            // (Android's row is inert; only the button attaches).
            .buttonStyle(.borderless)
        }
    }

    /// The pre-two-sided generic vehicle attachments (Android
    /// ProfileScreen.kt:256-270): a muted caption + one thumbnail row capped
    /// at `maxThumbs` (Android `MAX_THUMBS = 4`). Each thumb is tappable and
    /// opens the QuickLook viewer (AttachmentViewer — iOS-first improvement):
    /// the non-image file-name fallback tiles need viewing the MOST, since a
    /// PDF or unknown `bin` otherwise has no preview at all.
    private var otherFilesRow: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("profile_sts_other")
                .font(.footnote)
                .foregroundStyle(.secondary)
            HStack(spacing: 4) {
                ForEach(model.otherAttachments.prefix(Self.maxThumbs), id: \.id) { attachment in
                    Button {
                        openAttachment(attachment)
                    } label: {
                        AttachmentThumbView(
                            attachment: attachment,
                            fileURL: model.attachmentURL(attachment.fileName),
                        )
                        .frame(width: Self.thumbSide, height: Self.thumbSide)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(verbatim: (attachment.fileName as NSString).lastPathComponent))
                }
            }
        }
    }

    /// Opens the full-screen QuickLook viewer for one attachment. The URL
    /// resolves through the same store delegation as the thumbnails
    /// (`ProfileViewModel.attachmentURL` → `AttachmentStore.url(for:)`); the
    /// ORIGINAL file is previewed, never the 512 px thumbnail. A file that
    /// has vanished from disk (deleted externally) degrades to a log line —
    /// `AttachmentViewerState.presented` returns nil, no cover, no crash.
    private func openAttachment(_ attachment: AttachmentEntity) {
        guard let state = AttachmentViewerState.presented(
            for: attachment,
            fileURL: model.attachmentURL(attachment.fileName),
        ) else {
            // The file name stays out of the log (default privacy redaction
            // would mask it anyway).
            Self.viewerLogger.error("attachment viewer: file missing on disk, tap ignored")
            return
        }
        viewerState = state
    }

    /// The form's failure log — the ProfileViewModel convention (category
    /// "profile", failures surface in the log, not in catalog strings).
    private static let viewerLogger = Logger(
        subsystem: "com.carcarehelper.app.ios",
        category: "profile",
    )

    /// Android `MAX_THUMBS` (ProfileScreen.kt:308).
    private static let maxThumbs = 4

    /// The thumbnail side in points — Android's `.size(72.dp)` call sites
    /// (ProfileScreen.kt:263-267, 289-292).
    private static let thumbSide: CGFloat = 72

    /// The Android supportingText error line under the offending field; the
    /// catalog key localizes only through LocalizedStringKey — Text(String)
    /// renders verbatim (the verbatim-Text trap).
    private func errorCaption(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.footnote)
            .foregroundStyle(.red)
    }

    /// The iOS Form section header of the other profile sections: accent
    /// semibold, keeps the locale's own casing (VehicleStatsView's day
    /// headers do the same), the runtime `key` resolves only through
    /// LocalizedStringKey (the verbatim-Text trap).
    private func sectionHeader(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.accentColor)
            .textCase(nil)
    }

    /// The centered red delete action (Android ProfileContent.kt:210-219:
    /// an error-colored TextButton, center-aligned below the sections).
    private var dangerZoneSection: some View {
        Section {
            Button(role: .destructive) {
                confirmingDelete = true
            } label: {
                Text("vehicle_delete_action")
                    .frame(maxWidth: .infinity, alignment: .center)
            }
        }
    }

    /// Field order mirrors Android's VehicleProfileForm: name, make, model,
    /// year, VIN, СТС number. Editing a field clears its error flag (Android
    /// resets it in the onValueChange).
    private var fieldsSection: some View {
        Section {
            TextField("field_vehicle_name", text: $form.name)
            TextField("field_vehicle_make", text: $form.make)
                .onChange(of: form.make) { _, _ in form.makeError = false }
            if form.makeError {
                errorCaption("field_vehicle_make_empty")
            }
            TextField("field_vehicle_model", text: $form.model)
                .onChange(of: form.model) { _, _ in form.modelError = false }
            if form.modelError {
                errorCaption("field_vehicle_model_empty")
            }
            TextField("vehicle_field_year", text: $form.yearText)
                // Android KeyboardOptions(Number).
                .keyboardType(.numberPad)
                .onChange(of: form.yearText) { _, _ in form.yearError = false }
            if form.yearError {
                errorCaption("vehicle_field_year_invalid")
            }
            TextField("vehicle_field_vin", text: $form.vin)
            TextField("vehicle_field_sts", text: $form.stsNumber)
        }
    }

    /// Validates first: an invalid form stays open with its captions (Android
    /// `trySave` returns without dismissing); a valid one saves and closes
    /// (Android: onSaveProfile then onDismiss). CREATE mode instead awaits
    /// the insert and hands the new id to the caller before dismissing — a
    /// failed insert (nil id) keeps the sheet open with the typed values.
    private func save() {
        guard let input = form.validatedInput() else { return }
        if let vehicle {
            model.saveProfile(existing: vehicle, input: input)
            dismiss()
        } else {
            Task {
                guard let newId = await model.createVehicle(input) else { return }
                onCreated?(newId)
                dismiss()
            }
        }
    }
}

/// Scaled-down inline decoding of attachment photos — the counterpart of
/// Android's `AttachmentThumb` gate + `decodeScaledBitmap`
/// (ui/profile/AttachmentUi.kt:53-128): a non-image mime never attempts a
/// decode (nil without touching the file), and image data that will not
/// decode (a missing or corrupt file) yields nil too — the file-name text
/// shows instead. File-level so tests exercise it without a view.
enum AttachmentThumbs {
    /// Android `MAX_THUMB_DIMENSION` (AttachmentUi.kt:130).
    static let maxDimensionPx = 512

    /// Decodes the thumbnail of an attachment file, bounded to
    /// `maxDimensionPx` on its larger side (ImageIO downsampling — Android
    /// reaches the same via the power-of-two `inSampleSize` walk).
    static func thumbnail(
        mimeType: String,
        fileURL: URL,
        maxDimensionPx: Int = AttachmentThumbs.maxDimensionPx,
    ) -> CGImage? {
        // Android `isImage` (AttachmentUi.kt:64): anything not image/* falls
        // back to the file-name text without a decode.
        guard mimeType.hasPrefix("image/") else { return nil }
        guard let source = CGImageSourceCreateWithURL(fileURL as CFURL, nil) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            // Honor the encoded orientation, so portrait phone photos show
            // upright in the 72 pt slot.
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxDimensionPx,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

/// One attachment's small inline preview — the counterpart of Android's
/// `AttachmentThumb` (ui/profile/AttachmentUi.kt:59-94): images render as a
/// scaled-down, corner-clipped fill; anything else (PDF, unknown, undecodable)
/// renders the file name as text. The caller sizes the view (Android passes
/// `Modifier.size(72.dp)` at the call sites). The decode runs per row
/// identity, Android's `remember(attachment.id, attachment.fileName)`; until
/// it lands, the row shows the file-name text, then swaps to the photo.
private struct AttachmentThumbView: View {
    let attachment: AttachmentEntity
    /// The absolute file URL — the view model resolves the row's relative
    /// path through its (possibly test-redirected) store.
    let fileURL: URL

    @State private var thumbnail: CGImage?

    var body: some View {
        Group {
            if let cgImage = thumbnail {
                Image(
                    cgImage,
                    scale: 1,
                    orientation: .up,
                    // Android contentDescription = the file name.
                    label: Text(verbatim: (attachment.fileName as NSString).lastPathComponent),
                )
                .resizable()
                .scaledToFill()
                .clipShape(RoundedRectangle(cornerRadius: 8))
            } else {
                // The verbatim-Text trap in reverse: file names are data,
                // never catalog keys — Text(verbatim:) is mandatory here.
                Text(verbatim: (attachment.fileName as NSString).lastPathComponent)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .task(id: attachment.id) {
            thumbnail = AttachmentThumbs.thumbnail(
                mimeType: attachment.mimeType,
                fileURL: fileURL,
            )
        }
    }
}
