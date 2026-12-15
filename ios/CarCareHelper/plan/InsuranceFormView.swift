import ImageIO
import os
import PhotosUI
import SwiftUI
import Shared
import UniformTypeIdentifiers

/// The insurance type picker's options. OSAGO and KASKO persist their stable
/// ASCII ids (shared `InsuranceTypeNames`); the custom option persists the
/// user-typed name verbatim — the display layer maps the ids to localized
/// labels (`insurance_type_osago` / `insurance_type_kasko`) on both platforms.
enum InsuranceKind: String, Equatable, Hashable {
    case osago, kasko, custom

    /// The ids a stock kind persists under (shared InsuranceTypeNames.kt);
    /// any other persisted value is a user-named policy.
    private static let osagoId = "OSAGO"
    private static let kaskoId = "KASKO"

    /// The picker option a persisted kind opens with: stock by id, else
    /// custom (the generic «Other» bucket keeps any value renderable).
    init(typeName: String) {
        switch typeName {
        case Self.osagoId: self = .osago
        case Self.kaskoId: self = .kasko
        default: self = .custom
        }
    }

    /// The persisted kind for this option, given the typed custom label
    /// (Android `InsuranceTypeOption.persistedTypeName`); the label is
    /// already validated non-blank when the custom kind saves.
    func persistedTypeName(customLabel: String) -> String {
        switch self {
        case .osago: return Self.osagoId
        case .kasko: return Self.kaskoId
        case .custom: return customLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    /// The catalog key of the fixed label (OSAGO/KASKO/Other) — the blank
    /// fallback of the display name (Android `insuranceTypeLabel`).
    var labelKey: String {
        switch self {
        case .osago: return "insurance_type_osago"
        case .kasko: return "insurance_type_kasko"
        case .custom: return "insurance_type_custom"
        }
    }
}

/// Validation problems of the insurance form — the reachable subset of
/// Android's `InsuranceFormIssue` (InsuranceFormState.kt:12-19). The
/// END_EMPTY / END_INVALID / START_INVALID trio is out on purpose: those are
/// artifacts of Android's free-text date fields, while the iOS DatePickers
/// cannot hold an unparsable or empty value (the end picker is always armed —
/// the end date is required). Checking order mirrors `detectIssue`.
enum InsuranceFormIssue: Equatable {
    case customLabelEmpty, startAfterEnd, costInvalid
}

/// An insurance policy as entered in [InsuranceFormView]; `id == 0` creates a
/// new row — the Swift mirror of Android's `InsuranceFormInput`
/// (ui/plan/PlanViewModel.kt). Unlike the Android input, the row id
/// rides along (the established `PlanFormInput` shape) so the save call is a
/// single argument. [typeName] is the persisted kind: the stable stock id or
/// the user-named kind, trimmed non-blank by the validation.
struct InsuranceFormInput: Equatable {
    let id: Int64
    let typeName: String
    let insurer: String?
    let policyNumber: String?
    let startEpochDay: Int64?
    let endEpochDay: Int64
    let cost: Int64?
    let notes: String?
}

/// Pure insurance-display assembly: the row's name/details line and the
/// days-until-expiry badge — the Swift counterpart of Android's
/// `InsuranceListItem` + `InsuranceDaysBadge` (PlanListItems.kt:312-343,
/// PlanBadges.kt:86-117). File-level so tests exercise it without the view.
enum InsuranceDisplay {
    /// The persisted kind's display name: stock ids localize, a user-named
    /// kind shows its own name, blank falls back to «Other» (Android
    /// `insuranceTypeLabel`, InsuranceFormDialog.kt).
    static func displayName(_ entity: InsuranceEntity) -> String {
        let kind = InsuranceKind(typeName: entity.typeName)
        if kind == .custom {
            let trimmed = entity.typeName.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { return trimmed }
        }
        return TimelineFormatters.localizedLabel(kind.labelKey)
    }

    /// "Ingosstrakh · ХХХ 0123456789 · until 05.04.2026" — blank optionals
    /// drop out (Android `InsuranceListItem` details, PlanListItems.kt:328-333).
    static func detailsLine(_ entity: InsuranceEntity) -> String {
        var segments: [String] = []
        if let insurer = trimmed(entity.insurer) { segments.append(insurer) }
        if let number = trimmed(entity.policyNumber) { segments.append(number) }
        segments.append(PartsFormatters.format(
            "insurance_valid_until",
            TimelineFormatters.dayText(entity.endEpochDay),
        ))
        return segments.joined(separator: " · ")
    }

    /// Days until the policy expires — negative when already past.
    static func daysLeft(endEpochDay: Int64, todayEpochDay: Int64) -> Int64 {
        endEpochDay - todayEpochDay
    }

    /// The badge's urgency bucket — Android `InsuranceDaysBadge`'s
    /// 30/14/3 containers (PlanBadges.kt:94-104): expired and ≤3 days are
    /// the alarming red, ≤14 the approaching orange, ≤30 the calm accent,
    /// beyond it the neutral gray. Read per render — the badge tightens as
    /// days pass even while the row itself is unchanged.
    static func urgency(endEpochDay: Int64, todayEpochDay: Int64) -> InsuranceUrgency {
        switch daysLeft(endEpochDay: endEpochDay, todayEpochDay: todayEpochDay) {
        case ..<0: return .expired
        case ...3: return .immediate
        case ...14: return .soon
        case ...30: return .thisMonth
        default: return .calm
        }
    }

    /// The badge text decision — «Overdue» once past, else the days count
    /// (Android PlanBadges.kt:107-112); the value localizes the same keys
    /// every plan chip uses, so the tests pin the DECISION, not the string.
    static func isOverdueBadge(endEpochDay: Int64, todayEpochDay: Int64) -> Bool {
        daysLeft(endEpochDay: endEpochDay, todayEpochDay: todayEpochDay) < 0
    }

    private static func trimmed(_ raw: String?) -> String? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty else { return nil }
        return trimmed
    }
}

/// The badge buckets in display terms: red → orange → accent → gray, the
/// established iOS translation of the Material containers (PlanBadge doc:
/// accent for calm, red for alarming; orange is `PartsFormatters.barColor`'s
/// approaching tint).
enum InsuranceUrgency: Equatable {
    case expired, immediate, soon, thisMonth, calm

    var tint: Color {
        switch self {
        case .expired, .immediate: return .red
        case .soon: return .orange
        case .thisMonth: return .accentColor
        case .calm: return .secondary
        }
    }
}

/// Editable state of [InsuranceFormView], hoisted so the view stays dumb —
/// the Swift mirror of Android's `InsuranceFormState`
/// (InsuranceFormState.kt:26-82). Pure so the validation is testable without
/// the view; the start date is optional the platform way: a toggle arms the
/// DatePicker, an unarmed date saves nothing (Android: the blank field). The
/// end date is REQUIRED — its picker is always armed, which is exactly why
/// Android's END_EMPTY/END_INVALID have no iOS counterpart.
struct InsuranceFormState {
    /// The row being edited, or 0 while a new policy is being created.
    let editingId: Int64

    var kind = InsuranceKind.osago
    var customLabel = ""
    var insurer = ""
    var policyNumber = ""
    var hasStartDate = false
    var startDate: Date?
    /// Today by default — a neutral armed-picker value (Android leaves the
    /// text blank and demands typing; a native DatePicker cannot hold "no
    /// value").
    var endDate = PartsLogic.date(PartsLogic.todayEpochDay())
    var costText = ""
    var notes = ""
    var customLabelError = false
    var datesError = false
    var costError = false

    /// Seeds from the row being edited; nil opens the form for a new policy
    /// (Android: `InsuranceFormState(initial)`). Boxed KotlinLong? through
    /// locals — optional chaining into a boxed number stalls the Swift 6.3
    /// type-checker (iteration-1 lesson).
    init(editing: InsuranceEntity?) {
        editingId = editing?.id ?? 0
        guard let editing else { return }
        kind = InsuranceKind(typeName: editing.typeName)
        // A user-named kind opens with its own name in the label field; the
        // stock kinds never carry one (Android: the same decision).
        customLabel = kind == .custom ? editing.typeName : ""
        insurer = editing.insurer ?? ""
        policyNumber = editing.policyNumber ?? ""
        let boxedStart = editing.startEpochDay
        if let startDay = boxedStart.map({ $0.int64Value }) {
            startDate = PartsLogic.date(startDay)
            hasStartDate = true
        }
        endDate = PartsLogic.date(editing.endEpochDay)
        let boxedCost = editing.cost
        if let cost = boxedCost.map({ $0.int64Value }) {
            costText = String(cost)
        }
        notes = editing.notes ?? ""
    }

    /// The entered policy, or nil — with the offending fields flagged —
    /// while it has errors (Android InsuranceFormState.buildInput): the
    /// custom kind demands a label, an armed start must not sit after the
    /// end, the cost is optional but numeric when present; every text field
    /// trims and blank becomes nil.
    mutating func validatedInput() -> InsuranceFormInput? {
        var startEpochDay: Int64?
        if hasStartDate, let startDate {
            startEpochDay = PlanFormLogic.epochDay(from: startDate)
        }
        // The end picker is always armed with a real Date, so the conversion
        // cannot fail; the fallback only keeps the optional honest.
        let endEpochDay = PlanFormLogic.epochDay(from: endDate) ?? PartsLogic.todayEpochDay()
        let trimmedCost = costText.trimmingCharacters(in: .whitespacesAndNewlines)
        let cost = trimmedCost.isEmpty ? nil : Int64(trimmedCost)
        let trimmedCustomLabel = customLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        let issue = InsuranceFormState.detectIssue(
            kind: kind,
            customLabel: customLabel,
            startEpochDay: startEpochDay,
            endEpochDay: endEpochDay,
            costText: trimmedCost,
        )
        customLabelError = issue == .customLabelEmpty
        datesError = issue == .startAfterEnd
        costError = issue == .costInvalid
        guard issue == nil else { return nil }
        return InsuranceFormInput(
            id: editingId,
            // Android toInput: the stock ids persist as-is, the custom kind
            // persists its (validated non-blank) typed name.
            typeName: kind.persistedTypeName(customLabel: customLabel),
            insurer: trimmed(insurer),
            policyNumber: trimmed(policyNumber),
            startEpochDay: startEpochDay,
            endEpochDay: endEpochDay,
            cost: cost,
            notes: trimmed(notes),
        )
    }

    /// The checking order of Android `detectIssue` (InsuranceFormState.kt:
    /// 67-81) restricted to the issues the pickers can produce: the label
    /// may not be blank for the custom kind, and a blank cost means "not
    /// set" while non-blank must parse (Android toLongOrNull).
    static func detectIssue(
        kind: InsuranceKind,
        customLabel: String,
        startEpochDay: Int64?,
        endEpochDay: Int64,
        costText: String,
    ) -> InsuranceFormIssue? {
        let trimmedLabel = customLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        if kind == .custom && trimmedLabel.isEmpty { return .customLabelEmpty }
        if let startEpochDay, endEpochDay < startEpochDay { return .startAfterEnd }
        let trimmedCost = costText.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedCost.isEmpty && Int64(trimmedCost) == nil { return .costInvalid }
        return nil
    }

    private func trimmed(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}

/// Creates or edits an insurance policy: a kind (with a free label for the
/// custom one), optional insurer/policy number, an optional start and a
/// REQUIRED end date, an optional cost and notes — the iOS counterpart of
/// Android's `InsuranceFormDialog` (ui/plan/InsuranceFormDialog.kt).
/// Presented as a sheet; editing also offers the destructive delete action
/// (confirmed separately — Android dismissButton row, InsuranceFormDialog.kt:
/// 152-181). Editing additionally shows the documents section (Android
/// InsuranceDocumentsSection, InsuranceFormDialog.kt:311-359): attach a
/// photo (PhotosPicker, Android PickVisualMedia ImageOnly) or a PDF
/// (fileImporter, Android GetContent "application/pdf"), the first four
/// attachment thumbnails, each TAPPABLE into the full-screen QuickLook
/// viewer (AttachmentViewer — the established iOS-first improvement; the
/// Android dialog's thumbs have no click handler). A NEW policy shows the
/// save-first hint instead — the attachment rows need the owner id only the
/// saved row has.
///
/// The attachment session rides an ephemeral sheet-scoped [PlanViewModel]
/// built from the environment on appear (never `start()`ed — the tab's
/// streams stay out of it): the presenting tab owns its own model and the
/// sheet closure passes no reference, so the per-open-policy observation
/// (`observeInsuranceAttachments`) and the attach write
/// (`attachInsuranceFile`) live here for exactly the sheet's lifetime — the
/// same delivery semantics as Android's dialog-scoped stream.
struct InsuranceFormView: View {
    @State private var state: InsuranceFormState
    private let onSave: (InsuranceFormInput) -> Void
    private let onCancel: () -> Void
    /// Present only while editing; fires after the delete confirm (Android
    /// InsuranceFormActions.onDelete).
    private let onDelete: (() -> Void)?
    @State private var deleteConfirmPresented = false

    /// The currency symbol the cost field's label renders — the live
    /// @AppStorage read (CurrencyChoice.storageKey) so a Settings pick
    /// re-renders the label; the value itself is display-only, never
    /// converted (mirror of Android's composition-local in
    /// InsuranceFormDialog.kt).
    @AppStorage(CurrencyChoice.storageKey) private var currencyCode: String = CurrencyChoice.defaultValue.rawValue

    /// The manual-DI container — the sheet's ephemeral attachment model
    /// resolves the repositories against the same container the tabs use.
    /// Always injected in production (every presenting tree carries it).
    @Environment(AppDependencies.self) private var dependencies
    /// The shared vehicle selection — a construction argument of
    /// PlanViewModel; never read while the sheet is up (the attachment
    /// APIs take the policy id explicitly), only handed through.
    @Environment(VehicleSelectionStore.self) private var selection

    /// The sheet-scoped attachment session, created on appear for edit mode
    /// only (see the type comment); nil for new policies and before appear.
    @State private var attachmentModel: PlanViewModel?
    /// The photo awaiting consumption (Android onAttachPhoto →
    /// photoPicker.launch ImageOnly, InsuranceFormDialog.kt:138-142).
    @State private var pendingPhoto: PhotosPickerItem?
    /// The system file-import dialog (Android GetContent "application/pdf",
    /// InsuranceFormDialog.kt:143).
    @State private var pdfImportPresented = false
    /// The attachment whose full-screen QuickLook viewer is up — nil closes
    /// the cover (the presentation design lives on `AttachmentViewer`).
    @State private var viewerState: AttachmentViewerState?

    init(
        editing: InsuranceEntity?,
        onSave: @escaping (InsuranceFormInput) -> Void,
        onCancel: @escaping () -> Void,
        onDelete: (() -> Void)? = nil,
    ) {
        _state = State(initialValue: InsuranceFormState(editing: editing))
        self.onSave = onSave
        self.onCancel = onCancel
        self.onDelete = onDelete
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("insurance_field_type", selection: $state.kind) {
                        Text("insurance_type_osago").tag(InsuranceKind.osago)
                        Text("insurance_type_kasko").tag(InsuranceKind.kasko)
                        // The custom row shows the label being typed, like
                        // Android's dropdown items do
                        // (insuranceTypeLabel(option, form.customLabel)).
                        if trimmedCustomLabel.isEmpty {
                            Text("insurance_type_custom").tag(InsuranceKind.custom)
                        } else {
                            Text(verbatim: trimmedCustomLabel).tag(InsuranceKind.custom)
                        }
                    }
                    if state.kind == .custom {
                        TextField("insurance_field_custom_label", text: $state.customLabel)
                            .onChange(of: state.customLabel) { _, _ in state.customLabelError = false }
                        if state.customLabelError {
                            errorCaption("insurance_field_custom_label_empty")
                        }
                    }
                    TextField("insurance_field_insurer", text: $state.insurer)
                    TextField("insurance_field_policy_number", text: $state.policyNumber)
                }
                Section {
                    startDateToggle
                    if state.hasStartDate {
                        DatePicker(
                            "insurance_field_start_date",
                            selection: startDateBinding,
                            displayedComponents: .date,
                        )
                        .labelsHidden()
                        .accessibilityLabel(Text("insurance_field_start_date"))
                    }
                    DatePicker(
                        "insurance_field_end_date",
                        selection: $state.endDate,
                        displayedComponents: .date,
                    )
                    .labelsHidden()
                    .accessibilityLabel(Text("insurance_field_end_date"))
                    if state.datesError {
                        errorCaption("insurance_field_dates_invalid")
                    }
                }
                Section {
                    TextField(
                        PartsFormatters.format("insurance_field_cost", CurrencyChoice.stored.symbol),
                        text: $state.costText,
                    )
                        // Android KeyboardOptions(Number).
                        .keyboardType(.numberPad)
                        .onChange(of: state.costText) { _, _ in state.costError = false }
                    if state.costError {
                        errorCaption("plan_field_number_invalid")
                    }
                    TextField("plan_field_notes", text: $state.notes)
                }
                // The documents live at the dialog's end (Android
                // InsuranceDocumentsSection below the notes field): the
                // attach affordances and thumbs only for a saved row, the
                // save-first hint for a new one.
                if isEditing {
                    documentsSection
                } else {
                    saveFirstSection
                }
                if onDelete != nil {
                    Section {
                        Button(role: .destructive) {
                            deleteConfirmPresented = true
                        } label: {
                            Text("action_delete")
                        }
                    }
                }
            }
            .navigationTitle(titleKey)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("action_cancel", action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("action_save") {
                        if let input = state.validatedInput() {
                            onSave(input)
                        }
                    }
                }
            }
            .alert(
                Text("delete_confirm_title"),
                isPresented: $deleteConfirmPresented,
            ) {
                Button("action_delete", role: .destructive) {
                    onDelete?()
                }
                Button("action_cancel", role: .cancel) {}
            } message: {
                Text("delete_confirm_text_insurance")
            }
            .fileImporter(
                isPresented: $pdfImportPresented,
                allowedContentTypes: [.pdf],
            ) { result in
                guard case .success(let url) = result else { return }
                importPdf(at: url)
            }
            .fullScreenCover(item: $viewerState) { state in
                // Done nils the item — SwiftUI owns the dismissal (the
                // AttachmentViewer's type comment explains the route).
                AttachmentViewer(state: state) { viewerState = nil }
            }
            .onChange(of: pendingPhoto) { _, item in
                consumePickedPhoto(item)
            }
            .onAppear { startAttachmentSession() }
            .onDisappear { stopAttachmentSession() }
        }
    }

    private var isEditing: Bool { state.editingId != 0 }

    /// The nav title per mode as a LocalizedStringKey — SwiftUI renders
    /// `Text(String)` VERBATIM, so a ternary that inferred String would show
    /// the raw catalog key on screen (the verbatim-Text trap). Internal for
    /// the regression test.
    var titleKey: LocalizedStringKey {
        isEditing ? "insurance_form_title_edit" : "insurance_form_title_new"
    }

    private var trimmedCustomLabel: String {
        state.customLabel.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Arms/disarms the start date. Turning the toggle on without a stored
    /// date starts at today — a native DatePicker cannot hold "no value",
    /// which is exactly why the toggle exists (Android: the blank field).
    private var startDateToggle: some View {
        Toggle(
            "insurance_field_start_date",
            isOn: Binding(
                get: { state.hasStartDate },
                set: { on in
                    state.hasStartDate = on
                    if on, state.startDate == nil {
                        state.startDate = Date()
                    }
                },
            ),
        )
    }

    /// The armed date is never nil (see startDateToggle), so this binding
    /// only paper-walls the optional for the non-optional DatePicker
    /// parameter.
    private var startDateBinding: Binding<Date> {
        Binding(
            get: { state.startDate ?? Date() },
            set: { state.startDate = $0 },
        )
    }

    /// The Android supportingText error line under the offending field; the
    /// catalog key localizes only through LocalizedStringKey — Text(String)
    /// renders verbatim (the verbatim-Text trap).
    private func errorCaption(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.footnote)
            .foregroundStyle(.red)
    }

    // MARK: - Documents (Android InsuranceDocumentsSection, InsuranceFormDialog.kt:311-359)

    /// The attachments of the open policy — the ephemeral session's stream
    /// snapshot; empty until it delivers (and for new policies, where no
    /// session runs at all).
    private var attachments: [AttachmentEntity] {
        attachmentModel?.insuranceAttachments ?? []
    }

    /// The edit-mode documents section: the two attach routes (photo via
    /// PhotosPicker, PDF via the system importer — Android's
    /// PickVisualMedia ImageOnly and GetContent("application/pdf") pair,
    /// InsuranceFormDialog.kt:326-333) stacked full-width like Android's
    /// fillMaxWidth column — side by side the labels wrap on phone width —
    /// and the thumbnail row.
    private var documentsSection: some View {
        Section {
            VStack(alignment: .leading, spacing: Theme.cardSpacing) {
                PhotosPicker(selection: $pendingPhoto, matching: .images) {
                    Text("insurance_attach_photo")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                // Borderless keeps a stray row tap from firing the picker
                // (the VehicleProfileForm PhotosPicker style).
                .buttonStyle(.borderless)
                Button {
                    pdfImportPresented = true
                } label: {
                    Text("insurance_attach_pdf")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .buttonStyle(.borderless)
            }
            if !attachments.isEmpty {
                attachmentThumbs
            }
        } header: {
            sectionHeader("insurance_documents")
        }
    }

    /// The new-policy hint (Android insurance_save_first, bodySmall on
    /// onSurfaceVariant, InsuranceFormDialog.kt:345-351): attachment rows
    /// need the owner id, and only the saved row has one.
    private var saveFirstSection: some View {
        Section {
            Text("insurance_save_first")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    /// The first four attachment previews (Android `MAX_THUMBS = 4`,
    /// `.size(72.dp)`, spaced 4dp — InsuranceFormDialog.kt:334-344). Each is
    /// TAPPABLE into the QuickLook viewer, the established iOS-first
    /// improvement over Android's static thumbs.
    private var attachmentThumbs: some View {
        HStack(spacing: 4) {
            if let attachmentModel {
                ForEach(attachments.prefix(Self.maxThumbs), id: \.id) { attachment in
                    Button {
                        openAttachment(attachment)
                    } label: {
                        InsuranceAttachmentThumb(
                            attachment: attachment,
                            fileURL: attachmentModel.attachmentURL(attachment.fileName),
                        )
                        .frame(width: Self.thumbSide, height: Self.thumbSide)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(
                        Text(verbatim: (attachment.fileName as NSString).lastPathComponent),
                    )
                }
            }
        }
    }

    /// The iOS Form section header — the VehicleProfileForm style: accent
    /// semibold, the locale's own casing; the runtime `key` resolves only
    /// through LocalizedStringKey (the verbatim-Text trap).
    private func sectionHeader(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.accentColor)
            .textCase(nil)
    }

    /// Builds the sheet-scoped attachment session and subscribes the open
    /// policy's stream (Android: editingInsuranceId arms the flatMapLatest
    /// while the dialog shows). Edit mode only — a new policy has no owner
    /// id to observe. The ephemeral PlanViewModel never `start()`s: no tab
    /// stream runs here, just the attachment APIs (see the type comment).
    private func startAttachmentSession() {
        guard isEditing, attachmentModel == nil else { return }
        let model = PlanViewModel(dependencies: dependencies, selection: selection)
        model.observeInsuranceAttachments(insuranceId: state.editingId)
        attachmentModel = model
    }

    /// Stops the session with the sheet (Android: the dialog's stream dies
    /// with the dialog) — the observation cancels, the ephemeral model
    /// drops, its deinit cancels whatever remains.
    private func stopAttachmentSession() {
        attachmentModel?.observeInsuranceAttachments(insuranceId: nil)
        attachmentModel = nil
    }

    /// Android InsuranceFormActions.onAttachPhoto (InsuranceFormDialog.kt:
    /// 138-142): the pick hands the loaded bytes to `attachInsuranceFile`.
    /// The item resets first so picking the SAME photo twice still fires
    /// the change (the VehicleProfileForm rule).
    private func consumePickedPhoto(_ item: PhotosPickerItem?) {
        guard let item, let attachmentModel else { return }
        pendingPhoto = nil
        let insuranceId = state.editingId
        Task {
            let data = try? await item.loadTransferable(type: Data.self)
            // Android leaves the type to the content resolver; a picker item
            // reports UTTypes — a nil mime falls back in the view model.
            let mime = item.supportedContentTypes.first?.preferredMIMEType
            attachmentModel.attachInsuranceFile(
                data: data,
                mime: mime,
                insuranceId: insuranceId,
            )
        }
    }

    /// Android onAttachPdf (InsuranceFormDialog.kt:143, GetContent
    /// "application/pdf"): read the scoped URL's bytes and register, the
    /// same fire-and-forget task shape as the photo route.
    private func importPdf(at url: URL) {
        guard let attachmentModel else { return }
        let insuranceId = state.editingId
        Task {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            // An unreadable pick yields nil — the view model logs the save
            // failure, Android's unreadable-uri null-saver path.
            let data = try? Data(contentsOf: url)
            attachmentModel.attachInsuranceFile(
                data: data,
                // The importer only offers PDFs (allowedContentTypes) — the
                // same fixed type Android's GetContent contract implies.
                mime: UTType.pdf.preferredMIMEType,
                insuranceId: insuranceId,
            )
        }
    }

    /// Opens the full-screen QuickLook viewer for one attachment. The URL
    /// resolves through the same store delegation as the thumbnails; the
    /// ORIGINAL file is previewed, never the 512 px thumbnail. A file that
    /// has vanished from disk degrades to a log line —
    /// `AttachmentViewerState.presented` returns nil, no cover, no crash.
    private func openAttachment(_ attachment: AttachmentEntity) {
        guard let attachmentModel else { return }
        guard let viewer = AttachmentViewerState.presented(
            for: attachment,
            fileURL: attachmentModel.attachmentURL(attachment.fileName),
        ) else {
            // The file name stays out of the log (default privacy
            // redaction would mask it anyway).
            Self.viewerLogger.error("attachment viewer: file missing on disk, tap ignored")
            return
        }
        viewerState = viewer
    }

    /// The sheet's failure log — the PlanViewModel convention (category
    /// "plan", failures surface in the log, not in catalog strings).
    private static let viewerLogger = Logger(
        subsystem: "com.carcarehelper.app.ios",
        category: "plan",
    )

    /// Android `MAX_THUMBS` (InsuranceFormDialog.kt:386).
    private static let maxThumbs = 4

    /// The thumbnail side in points — Android's `.size(72.dp)`
    /// (InsuranceFormDialog.kt:339).
    private static let thumbSide: CGFloat = 72
}

/// One attachment's small inline preview — the same scaled-down decoding as
/// the profile form's thumb (VehicleProfileForm `AttachmentThumbView`, both
/// over the shared 512 px ImageIO pipeline in `AttachmentThumbs.thumbnail`):
/// images render corner-clipped fill, anything else (PDF, unknown,
/// undecodable) the file name as text. The profile's view is private to its
/// file, so this zone-local twin keeps the same behavior without touching
/// the profile zone. The decode runs per row identity (Android
/// `remember(attachment.id, attachment.fileName)`); until it lands, the row
/// shows the file-name text, then swaps to the photo.
private struct InsuranceAttachmentThumb: View {
    let attachment: AttachmentEntity
    /// The absolute file URL — resolved through the ephemeral session's
    /// (possibly test-redirected) store.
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
