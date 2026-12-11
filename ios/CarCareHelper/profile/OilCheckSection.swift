import SwiftUI
import Shared

/// The validated input of one recorded oil level check — the Swift mirror of
/// Android's `OilCheckInput` (ui/profile/OilCheckSection.kt:82-86). The
/// record dialog hands this over to `ProfileViewModel.recordOilCheck`; `km`
/// stays nil when the source had no odometer reading (or typed junk).
struct OilCheckInput {
    let epochDay: Int64
    let odometerKm: Int32?
    let levelPercent: Int32
}

/// Pure oil-check math — the Swift mirror of Android's `OilCheckDelta` +
/// `oilCheckRows` (ui/profile/OilCheckSection.kt:43-138). File-level (like
/// `ProfileStats`) so tests exercise it without a view or the view model.
enum OilCheckLogic {
    /// Statistics an interval must cover before its burn rate is shown
    /// (Android RATE_MIN_KM, OilCheckSection.kt:76).
    static let rateMinKm: Int32 = 1_000

    /// What the whole 0–100% level scale equals in millilitres (Android
    /// OIL_SCALE_MILLILITRES, OilCheckSection.kt:79) — a typical crankcase
    /// between min and max, so one percent point is 10 ml.
    static let scaleMillilitres: Int32 = 1_000

    /// The signed change between two consecutive checks (older → newer) —
    /// Android `OilCheckDelta` (OilCheckSection.kt:44-73).
    struct Delta {
        /// Newer level minus older level, in percent points.
        let levelPercent: Int32
        /// Newer date minus older date, in days.
        let days: Int64
        /// Newer odometer minus older odometer; nil unless BOTH checks carry
        /// one (Android keeps the km null under the same condition).
        let km: Int32?

        /// The same change in millilitres: the full 0–100% scale is
        /// `scaleMillilitres`, so one percent point is 10 ml. Magnitude only
        /// — the sign lives in `levelPercent` (Android `millilitres`).
        var millilitres: Int32 {
            abs(levelPercent) * scaleMillilitres / 100
        }

        /// Consumption rate of this interval — millilitres burned per
        /// 1000 km, computed exactly and rounded for display only (Android
        /// `mlPer1000Km`). The rate is SHOWN once the interval has covered
        /// `rateMinKm`: a top-up, a garage winter or a short hop carries no
        /// rate line, and a level increase (a top-up) shows none either.
        var mlPer1000Km: Int32? {
            guard let driven = km, driven >= rateMinKm, levelPercent < 0 else {
                return nil
            }
            return Int32((Double(millilitres) * 1000.0 / Double(driven)).rounded())
        }
    }

    /// One history row: the check itself plus its delta vs the previous
    /// (older) check, with that older interval's consumption rate for the
    /// dynamics comparison — Android `OilCheckRowUi` (OilCheckSection.kt:93-97).
    struct Row {
        let check: OilCheckEntity
        let delta: Delta?
        let previousMlPer1000Km: Int32?
    }

    /// Builds the display rows of a car's oil checks, newest first: each check
    /// except the oldest carries the simple delta vs the previous check by
    /// date (with or without an odometer) — the "−15% in 42 days / 3,100 km"
    /// consumption hint. No extrapolation (Android `oilCheckRows`).
    static func rows(checks: [OilCheckEntity]) -> [Row] {
        // epochDay descending, then id descending — Android's explicit
        // `compareByDescending(...).thenByDescending(...)` tie-break; the ids
        // are unique primary keys, so Swift's unstable sort is exact here.
        let ordered = checks.sorted {
            if $0.epochDay != $1.epochDay {
                return $0.epochDay > $1.epochDay
            }
            return $0.id > $1.id
        }
        let deltas = ordered.indices.map { index -> Delta? in
            guard ordered.indices.contains(index + 1) else { return nil }
            return delta(newer: ordered[index], older: ordered[index + 1])
        }
        return ordered.indices.map { index in
            // The comparison rate comes from the NEXT-OLDER interval —
            // Android `deltas.getOrNull(index + 1)?.mlPer1000Km`.
            let olderInterval = index + 1 < deltas.count ? deltas[index + 1] : nil
            return Row(
                check: ordered[index],
                delta: deltas[index],
                previousMlPer1000Km: olderInterval?.mlPer1000Km,
            )
        }
    }

    /// The delta between two adjacent (newer, older) checks — the per-index
    /// body of Android's `mapIndexed` fold (OilCheckSection.kt:111-130).
    private static func delta(newer: OilCheckEntity, older: OilCheckEntity) -> Delta {
        // Boxed Kotlin optionals are unwrapped through locals first (the
        // Swift 6.3 checker lesson) — `odometerKm` is a nullable Int.
        let newerKm = newer.odometerKm.map { $0.intValue }
        let olderKm = older.odometerKm.map { $0.intValue }
        let km: Int32?
        if let newerKm, let olderKm {
            km = Int32(newerKm - olderKm)
        } else {
            km = nil
        }
        return Delta(
            levelPercent: newer.levelPercent - older.levelPercent,
            days: newer.epochDay - older.epochDay,
            km: km,
        )
    }

    /// "+24" / "−13" / "0" for the rate-vs-previous comparison — Android
    /// `signedRateValue` (OilCheckSection.kt:317-322).
    static func signedRateValue(_ diff: Int32) -> String {
        if diff > 0 { return "+\(diff)" }
        if diff < 0 { return "−\(abs(diff))" }
        return "0"
    }
}

/// The «Oil level checks» card of the vehicle screens — the iOS counterpart
/// of Android's `OilCheckSection` (ui/profile/OilCheckSection.kt:148-246),
/// rendered inside the stats screen's list exactly where Android's
/// `VehicleStatsContent` stacks it above the statistics card. The reminder
/// interval (off / 7 / 14 / 30 / 60 days, persisted per car; off until the
/// first check exists anyway), the optional mileage interval next to it
/// (empty = not tracked by km; whole numbers greater than 0 only), the
/// «Record a check» action and the history of checks with per-interval
/// consumption hints. Measurement notifications only — the oil-change
/// proposal card lives on the Plan tab. Values arrive as plain state through
/// `state`; every mutation flows back through the callbacks (Android's
/// `OilCheckActions` bundle).
struct OilCheckSectionView: View {
    let state: OilCheckUiState
    let onIntervalChange: (Int32?) -> Void
    let onIntervalKmChange: (Int32?) -> Void
    let onRecordCheck: () -> Void
    let onDeleteCheck: (Int64) -> Void

    /// Off plus the cadences the section offers; nil is "off" (Android
    /// INTERVAL_CHOICES, OilCheckSection.kt:341). The segmented picker binds
    /// by INDEX — an Optional tag in a segmented picker does not always
    /// preselect, and the index map keeps the nil segment first-class.
    private static let intervalChoices: [Int32?] = [nil, 7, 14, 30, 60]

    /// The check awaiting its delete confirmation (Android `pendingDelete`).
    @State private var pendingDelete: OilCheckEntity?
    /// The km-interval field's text — local state re-synced from the
    /// persisted value (Android OilIntervalKmField's `remember(intervalKm)`).
    @State private var kmText = ""
    @State private var kmInvalid = false

    var body: some View {
        Section {
            intervalPicker
            if let days = state.intervalDays {
                // The caption and the km field exist only while the reminder
                // itself is on (Android OilCheckSection.kt:196-208).
                Text(verbatim: PartsFormatters.format("oil_interval_caption", Int(days)))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                kmIntervalField
            }
            Button("oil_record_check", action: onRecordCheck)
                .buttonStyle(.bordered)
            history
        } header: {
            sectionHeader("oil_section_title")
        }
        .alert(
            Text("delete_confirm_title"),
            isPresented: Binding(
                get: { pendingDelete != nil },
                set: { if !$0 { pendingDelete = nil } },
            ),
            presenting: pendingDelete,
        ) { check in
            // Deleting is the only way to fix a mistyped reading, so the
            // confirm names what goes: the date and the recorded level
            // (Android OilCheckSection.kt:229-245).
            Button("action_delete", role: .destructive) {
                pendingDelete = nil
                onDeleteCheck(check.id)
            }
            Button("action_cancel", role: .cancel) { pendingDelete = nil }
        } message: { check in
            Text(verbatim: PartsFormatters.format(
                "oil_delete_confirm_text",
                TimelineFormatters.dayText(check.epochDay),
                Int(check.levelPercent),
            ))
        }
    }

    // MARK: - Reminder interval (Android OilCheckSection.kt:180-208)

    private var intervalPicker: some View {
        Picker(
            "",
            selection: Binding(
                get: {
                    Self.intervalChoices.firstIndex { $0 == state.intervalDays } ?? 0
                },
                set: { onIntervalChange(Self.intervalChoices[$0]) },
            ),
        ) {
            ForEach(Self.intervalChoices.indices, id: \.self) { index in
                intervalChoiceLabel(Self.intervalChoices[index]).tag(index)
            }
        }
        .pickerStyle(.segmented)
        .labelsHidden()
        .accessibilityLabel(Text("oil_interval_label"))
    }

    /// "Off" for the nil segment, plain digits for the day counts (Android
    /// `intervalChoiceLabel`, OilCheckSection.kt:249-254).
    private func intervalChoiceLabel(_ choice: Int32?) -> some View {
        if let choice {
            return Text(verbatim: String(choice))
        } else {
            return Text("oil_interval_off")
        }
    }

    /// The optional mileage interval (Android OilIntervalKmField.kt:29-52):
    /// empty means "not tracked by km", otherwise a whole number greater
    /// than 0. Persisted on every valid value (the segmented days row works
    /// the same way); invalid input only flags the field and never writes.
    /// The shown text is local state re-synced from the persisted value —
    /// emissions only ever carry values this field itself produced, so
    /// re-syncing cannot clobber mid-typing input.
    private var kmIntervalField: some View {
        VStack(alignment: .leading, spacing: 2) {
            TextField("oilkm_interval_label", text: $kmText)
                .keyboardType(.numberPad)
                .onChange(of: kmText) { _, text in
                    persistKmInterval(text)
                }
                .onAppear {
                    kmText = Self.kmDisplayText(state.intervalKm)
                }
                .onChange(of: state.intervalKm) { _, newValue in
                    kmText = Self.kmDisplayText(newValue)
                }
            if kmInvalid {
                Text("oilkm_invalid")
                    .font(.footnote)
                    .foregroundStyle(.red)
            } else {
                Text("oilkm_interval_hint")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    /// Android `OilIntervalKmField.onValueChange`: blank clears the interval,
    /// a parseable number greater than 0 persists, everything else only
    /// flags the field (Kotlin `toIntOrNull` ≈ Swift `Int32(String)` — junk
    /// and out-of-range both parse to nil).
    private func persistKmInterval(_ text: String) {
        let parsed = Int32(text)
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            kmInvalid = false
            onIntervalKmChange(nil)
        } else if let parsed, parsed > 0 {
            kmInvalid = false
            onIntervalKmChange(parsed)
        } else {
            kmInvalid = true
        }
    }

    /// Plain digits or the empty string (Android `intervalKm?.toString()`).
    private static func kmDisplayText(_ km: Int32?) -> String {
        km.map { String($0) } ?? ""
    }

    // MARK: - History (Android OilCheckSection.kt:212-225 + 257-313)

    @ViewBuilder
    private var history: some View {
        let rows = OilCheckLogic.rows(checks: state.checks)
        if rows.isEmpty {
            Text("oil_history_empty")
                .font(.subheadline)
                .foregroundStyle(.secondary)
        } else {
            ForEach(rows, id: \.check.id) { row in
                historyRow(row)
            }
        }
    }

    /// One check line — date, level, odometer when set — plus the consumption
    /// hint and the burn-rate line below (Android `OilCheckHistoryRow`).
    private func historyRow(_ row: OilCheckLogic.Row) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 8) {
                Text(verbatim: TimelineFormatters.dayText(row.check.epochDay))
                    .font(.subheadline)
                Text(verbatim: PartsFormatters.format("oil_level_percent", Int(row.check.levelPercent)))
                    .font(.subheadline)
                Spacer(minLength: 8)
                if let km = row.check.odometerKm.map({ Int32($0.intValue) }) {
                    Text(verbatim: PartsFormatters.kilometersText(km))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Button {
                    pendingDelete = row.check
                } label: {
                    Image(systemName: "trash")
                }
                .foregroundStyle(.red)
                .accessibilityLabel(Text("oil_delete_check_cd"))
            }
            if let delta = row.delta {
                Text(verbatim: hintText(delta))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                if let rateLine = rateLine(delta, previous: row.previousMlPer1000Km) {
                    Text(verbatim: rateLine)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    /// «−15% (150 ml) in 42 days / 3,100 km»; the km part only when both
    /// checks had odometers (Android `oilHintText`, OilCheckSection.kt:326-338).
    private func hintText(_ delta: OilCheckLogic.Delta) -> String {
        let signedLevel =
            PartsFormatters.format(
                delta.levelPercent < 0 ? "oil_delta_down" : "oil_delta_up",
                abs(delta.levelPercent),
            )
            + PartsFormatters.format("oil_delta_ml", PartsFormatters.groupedNumber(Int64(delta.millilitres)))
        let days = Int(delta.days)
        var text = PartsFormatters.plural2("oil_hint_days", signedLevel, days)
        if let km = delta.km {
            text += PartsFormatters.format("oil_hint_km", PartsFormatters.groupedNumber(Int64(km)))
        }
        return text
    }

    /// The burn-rate line plus the comparison against the previous interval
    /// (Android OilCheckSection.kt:301-312); nil while no rate is shown.
    private func rateLine(_ delta: OilCheckLogic.Delta, previous: Int32?) -> String? {
        guard let rate = delta.mlPer1000Km else { return nil }
        let rateText = PartsFormatters.format("oil_consumption_rate", PartsFormatters.groupedNumber(Int64(rate)))
        let comparison = previous.map {
            PartsFormatters.format("oil_rate_vs_previous", OilCheckLogic.signedRateValue(rate - $0))
        }
        return [rateText, comparison].compactMap { $0 }.joined(separator: " ")
    }

    /// Android's StatsSubHeader styling, shared with the statistics card's
    /// headers in VehicleStatsView: a quiet primary-colored label, .textCase
    /// (nil) keeps the locale's casing; the runtime `key` resolves only
    /// through LocalizedStringKey — Text(String) renders verbatim (the
    /// verbatim-Text trap).
    private func sectionHeader(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.accentColor)
            .textCase(nil)
    }
}

/// The «Записать проверку» record sheet — the iOS counterpart of Android's
/// `OilCheckDialog` (ui/profile/OilCheckDialog.kt:42-114), presented as a
/// sheet (the app's modal-form shape, like the snooze sheet of the oil
/// proposal card) with Cancel/Save in the toolbar where Android's AlertDialog
/// carries TextButtons. Date (today by default), optional odometer and the
/// measured level 0–100%. The level is a slider snapped to 20% steps — a
/// dipstick is read in rough fractions and finer steps only make picking
/// harder; the live «N%» label says the exact snapped value. A check is
/// always valid: every field has a default, Save cannot produce garbage.
struct OilCheckDialogView: View {
    let onSave: (OilCheckInput) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var date = Date()
    @State private var odometerText = ""
    /// A fresh check most often reads "full" — the least dragging from there
    /// (Android DEFAULT_LEVEL_PERCENT = 100).
    @State private var levelPercent = 100.0

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    DatePicker("oil_field_date", selection: $date, displayedComponents: .date)
                    TextField("oil_field_odometer", text: $odometerText)
                        .keyboardType(.numberPad)
                    levelSlider
                }
            }
            .navigationTitle(Text("oil_check_dialog_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("action_cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("action_save", action: save)
                }
            }
        }
    }

    /// 20% snap steps — Android LEVEL_SLIDER_STEPS = 4 (4 snap points between
    /// the ends), and the percent label reads the snapped value.
    private var levelSlider: some View {
        let snapped = Int(levelPercent.rounded())
        return HStack(spacing: 8) {
            Slider(value: $levelPercent, in: 0...100, step: 20)
                .accessibilityLabel(Text(verbatim: PartsFormatters.format("oil_level_slider_cd", snapped)))
            Text(verbatim: PartsFormatters.format("oil_level_percent", snapped))
                .font(.body)
        }
    }

    /// Android's save payload (OilCheckDialog.kt:93-107): the date becomes an
    /// epoch day through the tested `PartsLogic.epochDay(from:)` bridge; the
    /// trimmed odometer is optional and silently nil when it does not parse.
    private func save() {
        let trimmed = odometerText.trimmingCharacters(in: .whitespacesAndNewlines)
        let input = OilCheckInput(
            epochDay: PartsLogic.epochDay(from: date),
            odometerKm: Int32(trimmed),
            levelPercent: Int32(levelPercent.rounded()),
        )
        onSave(input)
        dismiss()
    }
}
