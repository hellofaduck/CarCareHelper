import SwiftUI
import Shared

/// A service preset as entered in `ServicesPresetForm` — the Swift
/// counterpart of Android's `PresetFormInput` (ui/plan/PlanViewModel.kt:79);
/// `id == 0` creates a new row, any other id updates it.
struct PresetFormInput: Equatable {
    var id: Int64
    var name: String
    var contact: String?
    var address: String?
    var typicalWork: String?
    var mapsUrl: String?
}

/// Pure field state of the preset form, no SwiftUI — the validation and
/// normalization half of Android's PresetFormDialog (ui/plan/
/// PresetFormDialog.kt:44-49, 104-119): the name is required (an attempt to
/// save a blank one flags the error until the user types again), every other
/// field is optional and blank entries are saved as nil.
struct ServicesPresetFormState: Equatable {
    private(set) var name = ""
    private(set) var showsNameError = false
    var contact = ""
    var address = ""
    var typicalWork = ""
    var mapsUrl = ""

    /// The id this form writes to; 0 = insert a new row.
    private let editingId: Int64

    /// Keyed on the editing entity: opening the form for another preset
    /// prefills that preset's fields instead of showing stale values
    /// (Android keys every field on `editing?.id`, PresetFormDialog.kt:42-48).
    init(editing: ServicePresetEntity?) {
        editingId = editing?.id ?? 0
        if let editing {
            name = editing.name
            contact = editing.contact ?? ""
            address = editing.address ?? ""
            typicalWork = editing.typicalWork ?? ""
            mapsUrl = editing.mapsUrl ?? ""
        }
    }

    /// The editing keystroke also clears a shown error
    /// (PresetFormDialog.kt:60-63).
    mutating func setName(_ newValue: String) {
        name = newValue
        showsNameError = false
    }

    /// Validates and normalizes the fields for saving — nil (with the name
    /// error flipped on) for a blank name, mirroring the confirm-button body
    /// (PresetFormDialog.kt:106-119).
    mutating func attemptSave() -> PresetFormInput? {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmedName.isEmpty {
            showsNameError = true
            return nil
        }
        return PresetFormInput(
            id: editingId,
            name: trimmedName,
            contact: normalized(contact),
            address: normalized(address),
            typicalWork: normalized(typicalWork),
            mapsUrl: normalized(mapsUrl),
        )
    }

    /// `trim().ifBlank { null }` (PresetFormDialog.kt:114-117).
    private func normalized(_ value: String) -> String? {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}

/// Creates or edits a service preset: name is required, contact, address,
/// typical work and a direct maps link are optional hints for later plan
/// items and the services tab. Editing an existing preset also offers a
/// destructive delete action — plans that reference the preset keep their
/// rows and their own title text (presetId is a nullable soft link). The
/// sheet counterpart of Android's PresetFormDialog (ui/plan/
/// PresetFormDialog.kt), presented from the Services tab.
struct ServicesPresetForm: View {
    @State private var state: ServicesPresetFormState
    /// The Android dialog chains a DeleteConfirmDialog on top of the form
    /// (PresetFormDialog.kt:146-155); the iOS counterpart is a confirmation
    /// alert with the same catalog title and text.
    @State private var showsDeleteConfirm = false
    @Environment(\.dismiss) private var dismiss

    /// nil = creating a new service; non-nil = editing that preset (the
    /// fields come prefilled and the delete action is offered).
    private let editing: ServicePresetEntity?
    private let onSave: (PresetFormInput) -> Void
    private let onDelete: () -> Void

    init(
        editing: ServicePresetEntity?,
        onSave: @escaping (PresetFormInput) -> Void,
        onDelete: @escaping () -> Void,
    ) {
        self.editing = editing
        self.onSave = onSave
        self.onDelete = onDelete
        _state = State(initialValue: ServicesPresetFormState(editing: editing))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("plan_preset_field_name", text: nameBinding)
                    if state.showsNameError {
                        // The supportingText under the name field
                        // (PresetFormDialog.kt:66-71).
                        Text("plan_preset_field_name_empty")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    TextField("plan_preset_field_contact", text: $state.contact)
                    TextField("plan_preset_field_address", text: $state.address)
                    // The one multi-line field (Android omits singleLine on
                    // it, PresetFormDialog.kt:89-94).
                    TextField(
                        "plan_preset_field_typical_work",
                        text: $state.typicalWork,
                        axis: .vertical,
                    )
                    TextField("services_field_maps_url", text: $state.mapsUrl)
                }
                if editing != nil {
                    Section {
                        Button("action_delete", role: .destructive) {
                            showsDeleteConfirm = true
                        }
                    }
                }
            }
            .navigationTitle(Text("plan_preset_dialog_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    // Android's dismiss button (PresetFormDialog.kt:139-141);
                    // the sheet(item:) binding clears the target on dismiss.
                    Button("action_cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("action_save") { save() }
                }
            }
            .alert(
                "delete_confirm_title",
                isPresented: $showsDeleteConfirm,
            ) {
                Button("action_delete", role: .destructive) { onDelete() }
                Button("action_cancel", role: .cancel) {}
            } message: {
                Text("delete_confirm_text_preset")
            }
        }
    }

    /// Typing also resets a shown error (Android resets `nameError` on every
    /// value change, PresetFormDialog.kt:60-63) — hence a custom binding
    /// instead of `$state.name`.
    private var nameBinding: Binding<String> {
        Binding(
            get: { state.name },
            set: { state.setName($0) },
        )
    }

    /// A blank name keeps the sheet open with the field error
    /// (PresetFormDialog.kt:106-110); a valid form hands the normalized
    /// input to the parent, which dismisses and saves.
    private func save() {
        if let input = state.attemptSave() {
            onSave(input)
        }
    }
}
