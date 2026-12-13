import PhotosUI
import SwiftUI

struct LedgerView: View {
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var ledger: LedgerStore
    @ObservedObject private var paymentInbox = PaymentInbox.shared
    @State private var month = LedgerDates.startOfMonth(Date())
    @State private var search = ""
    @State private var searching = false
    @State private var activeSheet: LedgerSheet?
    @State private var selectedScreenshot: PhotosPickerItem?
    @State private var screenshotError: String?
    @State private var showingModelSettings = false
    @FocusState private var searchFocused: Bool

    var body: some View {
        let monthly = LedgerDates.entries(ledger.entries, inMonthOf: month)
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        let visible = query.isEmpty ? monthly : monthly.filter { $0.matches(query) }
        let days = Dictionary(grouping: visible) { LedgerDates.calendar.startOfDay(for: $0.date) }

        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    if ledger.loadFailed {
                        ContentUnavailableView("账本暂时打不开", systemImage: "exclamationmark.circle")
                    } else {
                        if searching {
                            searchField
                        }

                        MonthSummaryCard(totals: LedgerTotals(monthly), month: month) {
                            activeSheet = .monthPicker
                        } showStatistics: {
                            activeSheet = .statistics
                        }

                        Text("记账明细")
                            .font(.title3.weight(.semibold))
                            .accessibilityAddTraits(.isHeader)

                        if days.isEmpty {
                            emptyState(isSearching: !query.isEmpty)
                        }
                        ForEach(days.keys.sorted(by: >), id: \.self) { day in
                            DayCard(day: day, entries: days[day, default: []], showsTotals: query.isEmpty) { entry in
                                searchFocused = false
                                activeSheet = .editor(entry)
                            }
                        }
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 8)
                .padding(.bottom, 16)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .background(LedgerCanvas())
            .navigationTitle("账本")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        showingModelSettings = true
                    } label: {
                        Image(systemName: "gearshape")
                    }
                    .accessibilityLabel("识别模型")
                }
                ToolbarItem(placement: .primaryAction) {
                    if !ledger.loadFailed {
                        PhotosPicker(selection: $selectedScreenshot, matching: .images) {
                            Image(systemName: "viewfinder")
                        }
                        .accessibilityLabel("识别支付截图")
                    }
                }
                ToolbarItem(placement: .primaryAction) {
                    if !ledger.loadFailed {
                        Button {
                            searching.toggle()
                            if !searching {
                                search = ""
                                searchFocused = false
                            }
                        } label: {
                            Image(systemName: searching ? "xmark" : "magnifyingglass")
                        }
                        .accessibilityLabel(searching ? "关闭搜索" : "搜索账目")
                    }
                }
            }
            .safeAreaInset(edge: .bottom) {
                addButton
            }
            .task(id: selectedScreenshot) {
                guard let item = selectedScreenshot else { return }
                do {
                    guard let data = try await item.loadTransferable(type: Data.self) else {
                        throw PaymentRecognitionError.unreadableScreenshot
                    }
                    let draft = try await PaymentRecognition.recognize(data)
                    try Task.checkCancellation()
                    if draft.kind == .internalTransfer {
                        screenshotError = draft.internalTransferMessage
                    } else {
                        paymentInbox.pending = draft
                    }
                } catch {
                    if !Task.isCancelled { screenshotError = paymentErrorMessage(error) }
                }
                if !Task.isCancelled { selectedScreenshot = nil }
            }
            .task {
                #if DEBUG
                do {
                    try PaymentAPIKey.importDevelopmentConfig()
                } catch {
                    screenshotError = paymentErrorMessage(error)
                }
                #endif
            }
            .alert("支付截图识别", isPresented: Binding(
                get: { screenshotError != nil },
                set: { if !$0 { screenshotError = nil } }
            )) {
                Button("好", role: .cancel) { screenshotError = nil }
            } message: {
                Text(screenshotError ?? "")
            }
            .sheet(isPresented: $showingModelSettings) {
                PaymentModelSettings()
            }
            .onChange(of: paymentInbox.pending, initial: true) { _, draft in
                showPayment(draft)
            }
            .onChange(of: paymentInbox.entryToOpen, initial: true) { _, _ in
                openPendingEntry()
            }
            .onChange(of: scenePhase, initial: true) { _, phase in
                guard phase == .active else { return }
                // 快捷指令在后台写盘，回到前台先重读，才能看到并打开刚记的那笔。
                ledger.reloadFromDisk()
                openPendingEntry()
            }
            .sheet(item: $activeSheet, onDismiss: {
                openPendingEntry()
                showPayment(paymentInbox.pending)
            }) { sheet in
                switch sheet {
                case .monthPicker:
                    LedgerMonthPicker(month: $month)
                case .statistics:
                    LedgerStatistics(month: month, entries: monthly)
                case .editor(let entry):
                    EntryEditor(entry: entry, date: dateForNewEntry) { savedDate in
                        showSavedMonth(savedDate)
                    }
                case .payment(let draft):
                    EntryEditor(entry: nil, date: Date(), paymentDraft: draft) { savedDate in
                        showSavedMonth(savedDate)
                    }
                }
            }
        }
    }

    private func openPendingEntry() {
        guard activeSheet == nil, let id = paymentInbox.pendingEntryID else { return }
        var entry = ledger.entries.first { $0.id == id }
        if entry == nil {
            // 记录是后台进程写的，本进程还没读到。
            ledger.reloadFromDisk()
            entry = ledger.entries.first { $0.id == id }
        }
        guard let entry else { return }
        paymentInbox.clearPendingEntry(id)
        searchFocused = false
        showSavedMonth(entry.date)
        activeSheet = .editor(entry)
    }

    private func paymentErrorMessage(_ error: Error) -> String {
        (error as? PaymentRecognitionError)?.errorDescription ?? "暂时无法识别支付截图，请重试。"
    }

    private func showPayment(_ draft: PaymentDraft?) {
        guard let draft, activeSheet == nil, !ledger.loadFailed else { return }
        searchFocused = false
        activeSheet = .payment(draft)
        paymentInbox.pending = nil
    }

    private func showSavedMonth(_ date: Date) {
        month = LedgerDates.startOfMonth(date)
        search = ""
        searching = false
    }

    private var dateForNewEntry: Date {
        let today = Date()
        return LedgerDates.startOfMonth(today) == month ? today : month
    }

    private var searchField: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField("搜索分类或备注", text: $search)
                .focused($searchFocused)
                .onAppear { searchFocused = true }
            if !search.isEmpty {
                Button {
                    search = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("清空搜索")
            }
        }
        .padding(12)
        .background(.background, in: RoundedRectangle(cornerRadius: 14))
    }

    private var addButton: some View {
        Button {
            searchFocused = false
            activeSheet = .editor(nil)
        } label: {
            Label("记一笔", systemImage: "plus")
                .font(.headline)
                .frame(maxWidth: .infinity, minHeight: 32)
        }
        .buttonStyle(.borderedProminent)
        .tint(LedgerColors.action)
        .controlSize(.large)
        .disabled(ledger.loadFailed)
        .frame(maxWidth: 604)
        .padding(.horizontal, 18)
        .padding(.top, 8)
        .padding(.bottom, 6)
        .frame(maxWidth: .infinity)
        .background(.regularMaterial)
    }

    private func emptyState(isSearching: Bool) -> some View {
        ContentUnavailableView(
            isSearching ? "没有匹配的记录" : "这个月还没有记录",
            systemImage: isSearching ? "magnifyingglass" : "list.bullet.rectangle"
        )
        .frame(maxWidth: .infinity)
        .background(.background, in: RoundedRectangle(cornerRadius: 18))
    }
}

private enum LedgerSheet: Identifiable {
    case monthPicker
    case statistics
    case editor(LedgerEntry?)
    case payment(PaymentDraft)

    var id: String {
        switch self {
        case .monthPicker: "month"
        case .statistics: "statistics"
        case .editor(let entry): entry?.id.uuidString ?? "new-entry"
        case .payment: "payment"
        }
    }
}

private struct DayCard: View {
    let day: Date
    let entries: [LedgerEntry]
    let showsTotals: Bool
    let edit: (LedgerEntry) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            heading
                .padding(.vertical, 13)

            ForEach(entries) { entry in
                Divider()
                Button {
                    edit(entry)
                } label: {
                    EntryRow(entry: entry)
                        .padding(.vertical, 11)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14)
        .background(.background, in: RoundedRectangle(cornerRadius: 18))
    }

    private var heading: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                dayLabel
                Spacer(minLength: 0)
                totalsLabel
            }
            VStack(alignment: .leading, spacing: 6) {
                dayLabel
                totalsLabel
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private var dayLabel: some View {
        Text(day, format: .dateTime.month(.defaultDigits).day().weekday(.abbreviated).locale(LedgerDates.locale))
            .font(.subheadline.weight(.semibold))
    }

    @ViewBuilder private var totalsLabel: some View {
        if showsTotals {
            let totals = LedgerTotals(entries)
            Text("支 \(Money.format(totals.expense)) · 收 \(Money.format(totals.income))")
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
    }
}

private struct EntryRow: View {
    let entry: LedgerEntry

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: entry.direction.icon(for: entry.displayCategory))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(entry.isIncome ? LedgerColors.income : LedgerColors.expense)
                .frame(width: 36, height: 36)
                .background(
                    (entry.isIncome ? LedgerColors.income : LedgerColors.expense).opacity(0.12),
                    in: RoundedRectangle(cornerRadius: 11)
                )
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 4) {
                Text(entry.displayCategory)
                    .font(.subheadline.weight(.semibold))
                HStack(spacing: 5) {
                    Text(entry.date, format: .dateTime.hour(.defaultDigits(amPM: .omitted)).minute())
                    if !entry.note.isEmpty {
                        Text("·")
                            .accessibilityHidden(true)
                        Text(entry.note)
                            .lineLimit(2)
                    }
                }
                .font(.footnote)
                .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Text(Money.format(entry.isIncome ? entry.amountInCents : -entry.amountInCents))
                .font(.subheadline.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(entry.isIncome ? LedgerColors.income : Color.primary)
        }
        .accessibilityElement(children: .combine)
    }
}
