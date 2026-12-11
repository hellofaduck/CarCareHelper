import SwiftUI
import UniformTypeIdentifiers

/// "Data" section on the Settings tab — the iOS counterpart of Android's
/// `ImportSection` (ui/settings/ImportSection.kt): one action opens the
/// source chooser between MyCar JSON and the legacy CSV export; the picked
/// file (user-picked local file only — no network) imports through the
/// matching shared pipeline, and the result sheet shows the summary line, an
/// optional reroute note and the first skipped rows.
struct ImportSection: View {
    /// Manual DI container from the environment (RootView injects it): the
    /// repositories the import pipelines write to.
    private let dependencies: AppDependencies

    /// The shared vehicle-selection store (plumbed from the tab through to
    /// the view model — the CSV import target resolves through it). Plumbing
    /// only.
    private let selection: VehicleSelectionStore

    /// The section's state machine (idle → running → result), constructed
    /// once per tab lifetime — State keeps it alive across re-renders, the
    /// same role Android's ViewModel plays.
    @State private var model: ImportViewModel

    /// The source chooser (Android ImportFormatChooserDialog).
    @State private var showsChooser = false
    /// Two separate pickers: each carries its own allowed content type
    /// (UTType .commaSeparatedText for CSV, .json for MyCar) so a re-pick of
    /// the other source always re-opens with the right filter.
    @State private var showsCsvPicker = false
    @State private var showsJsonPicker = false

    init(dependencies: AppDependencies, selection: VehicleSelectionStore) {
        self.dependencies = dependencies
        self.selection = selection
        _model = State(initialValue: ImportViewModel(dependencies: dependencies, selection: selection))
    }

    var body: some View {
        @Bindable var model = model
        Section {
            Text("import_hint")
                .foregroundStyle(.secondary)
            Button {
                showsChooser = true
            } label: {
                // Literal per branch — a Text(ternary) would render the raw
                // keys (verbatim-text trap).
                if model.running {
                    Text("import_running")
                } else {
                    Text("import_action")
                }
            }
            .disabled(model.running)
        } header: {
            Text("import_section_title")
        }
        .confirmationDialog(
            "import_choose_title",
            isPresented: $showsChooser,
            titleVisibility: .visible,
        ) {
            // Android order: MyCar JSON first, CSV second. The cancel row is
            // supplied by SwiftUI (action_cancel's system equivalent).
            Button("import_choose_mycar") {
                showsJsonPicker = true
            }
            Button("import_choose_csv") {
                showsCsvPicker = true
            }
        }
        .fileImporter(
            isPresented: $showsCsvPicker,
            allowedContentTypes: [.commaSeparatedText],
        ) { result in
            handlePick(result, chosen: .csv)
        }
        .fileImporter(
            isPresented: $showsJsonPicker,
            allowedContentTypes: [.json],
        ) { result in
            handlePick(result, chosen: .myCarJson)
        }
        // One-shot read failures (import_read_failed) — the alert
        // counterpart of Android's snackbar for ImportUiEvent.Failed.
        .alert(
            "import_read_failed",
            isPresented: Binding(
                get: { model.showsReadFailure },
                set: { _ in model.acknowledgeReadFailure() },
            ),
        ) {}
        .sheet(isPresented: Binding(
            get: { model.result != nil },
            set: { if !$0 { model.dismissResult() } },
        )) {
            if let result = model.result {
                ImportResultSheet(result: result, onDismiss: { model.dismissResult() })
            }
        }
    }

    /// Hands the picked file over to the state machine; a dismissed or
    /// cancelled picker does nothing (Android: uri == null → no-op), any
    /// other picker error reports the read failure.
    private func handlePick(_ result: Result<URL, any Error>, chosen: ImportFormat) {
        switch result {
        case .success(let url):
            Task { await model.importPickedFile(at: url, chosen: chosen) }
        case .failure(let error):
            if let cocoa = error as? CocoaError, cocoa.code == .userCancelled {
                return
            }
            model.reportReadFailure()
        }
    }
}

/// Import outcome sheet — the counterpart of Android's `ImportResultDialog`
/// (an AlertDialog with a single OK): the summary line, an optional reroute
/// note and the error list collapsed by default, expanding to the first
/// maxErrorLines skipped rows plus an "+N more" cutoff.
private struct ImportResultSheet: View {
    let result: ImportResult
    let onDismiss: () -> Void

    /// Collapsed by default; a fresh result starts a fresh sheet (and state).
    @State private var errorsExpanded = false

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 8) {
                // Dynamically assembled catalog lines render verbatim —
                // Text(String) is the correct overload here (the raw-key
                // trap only bites key literals smuggled through variables).
                Text(ImportFormatters.summaryLine(for: result))
                if let note = ImportFormatters.rerouteNote(for: result) {
                    Text(note)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                errorList
                Spacer()
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
            .navigationTitle(Text("import_result_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("import_result_ok") {
                        onDismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }

    /// Collapsed by default; expands to the first maxErrorLines skipped rows
    /// (Android ErrorList).
    @ViewBuilder
    private var errorList: some View {
        let lines = ImportFormatters.errorLines(for: result)
        if !lines.isEmpty {
            Button {
                errorsExpanded.toggle()
            } label: {
                Text(ImportFormatters.errorsToggleTitle(
                    count: lines.count,
                    expanded: errorsExpanded,
                ))
            }
            if errorsExpanded {
                ForEach(lines.prefix(ImportFormatters.maxErrorLines).indices, id: \.self) { index in
                    Text(lines[index])
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                if lines.count > ImportFormatters.maxErrorLines {
                    Text(ImportFormatters.moreErrorsLine(for: lines.count))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }
}
