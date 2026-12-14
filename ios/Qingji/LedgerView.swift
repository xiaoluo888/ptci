import PhotosUI
import SwiftUI

struct LedgerView: View {
    @Environment(\.scenePhase) private var scenePhase
    @EnvironmentObject private var ledger: LedgerStore
    @ObservedObject private var paymentInbox = PaymentInbox.shared
    @State private var today = LedgerDates.calendar.startOfDay(for: Date())
    @State private var selectedMonth: Date?
    @State private var period: LedgerPeriod = .month
    @State private var search = ""
    @State private var searching = false
    @State private var activeSheet: LedgerSheet?
    @State private var selectedScreenshot: PhotosPickerItem?
    @State private var screenshotError: String?
    @State private var showingModelSettings = false
    @FocusState private var searchFocused: Bool

    var body: some View {
        let date = selectedMonth ?? today
        let overview = LedgerOverview(ledger.entries, date: date, selected: period)
        let periodName = selectedMonth == nil ? period.rawValue : "当月"
        let dateLabel = period.dateLabel(for: date)
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
        let visible = query.isEmpty ? overview.entries : overview.entries.filter { $0.matches(query) }
        let calendar = LedgerDates.calendar
        let days = Dictionary(grouping: visible) { calendar.startOfDay(for: $0.date) }

        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    header.id("top")
                    if ledger.loadFailed {
                        ContentUnavailableView("账本暂时打不开", systemImage: "exclamationmark.circle")
                    } else {
                        if searching { searchField }
                        LedgerSummary(
                            totals: overview.totals, period: $period,
                            historicalMonth: selectedMonth == nil ? nil : dateLabel,
                            pickMonth: { activeSheet = .monthPicker },
                            returnToCurrent: { selectedMonth = nil }
                        )

                        if !overview.breakdown.slices.isEmpty {
                            ExpenseBreakdown(breakdown: overview.breakdown)
                                .onTapGesture { activeSheet = .statistics }
                                .accessibilityAction(named: "查看全部分类") { activeSheet = .statistics }
                        }
                        if days.isEmpty {
                            emptyState(periodName: periodName, isSearching: !query.isEmpty)
                        }
                        ForEach(days.keys.sorted(by: >), id: \.self) { day in
                            DayCard(day: day, today: today, entries: days[day, default: []],
                                    showsTotals: query.isEmpty) { entry in
                                searchFocused = false
                                activeSheet = .editor(entry)
                            }
                        }
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 4)
                .padding(.bottom, 16)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .foregroundStyle(LedgerColors.ink)
            .background(LedgerColors.paper.ignoresSafeArea())
            .safeAreaInset(edge: .bottom, spacing: 0) {
                HStack(spacing: 0) {
                    navigationButton("账本", icon: "receipt", selected: true) {
                        withAnimation { scroll.scrollTo("top", anchor: .top) }
                    }
                    navigationButton("统计", icon: "chart.pie") {
                        activeSheet = .statistics
                    }
                    .disabled(ledger.loadFailed)
                    navigationButton("设置", icon: "slider.horizontal.3") {
                        showingModelSettings = true
                    }
                }
                .padding(.top, 6)
                .background(LedgerColors.paper.ignoresSafeArea(edges: .bottom))
                .overlay(alignment: .top) { Divider() }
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
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
                refreshDate()
            }
            .onChange(of: scenePhase, initial: true) { _, phase in
                guard phase == .active else { return }
                refreshDate()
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
                    LedgerMonthPicker(month: Binding(
                        get: { LedgerDates.startOfMonth(date) },
                        set: selectMonth
                    ))
                case .statistics:
                    LedgerStatistics(dateLabel: dateLabel, periodName: periodName, entries: overview.entries)
                case .editor(let entry):
                    EntryEditor(entry: entry, date: dateForNewEntry) { savedDate in
                        revealEntry(savedDate)
                    }
                case .payment(let draft):
                    EntryEditor(entry: nil, date: Date(), paymentDraft: draft) { savedDate in
                        revealEntry(savedDate)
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
        revealEntry(entry.date)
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

    private func refreshDate() {
        today = LedgerDates.calendar.startOfDay(for: Date())
        if selectedMonth == LedgerDates.startOfMonth(today) { selectedMonth = nil }
    }

    private func selectMonth(_ date: Date) {
        let month = LedgerDates.startOfMonth(date)
        selectedMonth = month == LedgerDates.startOfMonth(today) ? nil : month
        period = .month
    }

    private func revealEntry(_ date: Date) {
        if !period.range(containing: selectedMonth ?? today).contains(date) {
            selectMonth(date)
        }
        search = ""
        searching = false
    }

    private var dateForNewEntry: Date {
        selectedMonth ?? Date()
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

    private var header: some View {
        HStack(spacing: 8) {
            TimelineView(.everyMinute) { context in
                Text(greeting(at: context.date))
                    .font(.footnote)
                    .foregroundStyle(LedgerColors.muted)
            }
            Spacer()
            Button {
                searching.toggle()
                if !searching {
                    search = ""
                    searchFocused = false
                }
            } label: {
                Image(systemName: searching ? "xmark" : "magnifyingglass")
                    .foregroundStyle(LedgerColors.muted)
                    .frame(width: 40, height: 44)
            }
            .accessibilityLabel(searching ? "关闭搜索" : "搜索账目")
            PhotosPicker(selection: $selectedScreenshot, matching: .images) {
                headerIcon("photo.badge.magnifyingglass")
            }
            .accessibilityLabel("识别支付截图")
            Button {
                searchFocused = false
                activeSheet = .editor(nil)
            } label: {
                headerIcon("plus")
            }
            .accessibilityLabel("记一笔")
        }
        .buttonStyle(.plain)
        .disabled(ledger.loadFailed)
    }

    private func greeting(at time: Date) -> String {
        switch LedgerDates.calendar.component(.hour, from: time) {
        case 0..<6: "凌晨了"
        case 6..<11: "早上好"
        case 11..<14: "中午好"
        case 14..<18: "下午好"
        default: "晚上好"
        }
    }

    private func headerIcon(_ name: String) -> some View {
        Image(systemName: name)
            .font(.title3.weight(.medium))
            .frame(width: 44, height: 44)
            .background(LedgerColors.surface, in: Circle())
    }

    private func navigationButton(_ title: String, icon: String, selected: Bool = false,
                                  action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.title3.weight(.medium))
                Text(title).font(.caption)
            }
            .frame(maxWidth: .infinity, minHeight: 48)
            .foregroundStyle(selected ? LedgerColors.action : LedgerColors.muted)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func emptyState(periodName: String, isSearching: Bool) -> some View {
        ContentUnavailableView(
            isSearching ? "没有匹配的记录" : "\(periodName)还没有记录",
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
    let today: Date
    let entries: [LedgerEntry]
    let showsTotals: Bool
    let edit: (LedgerEntry) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(dayLabel)
                    .font(.subheadline)
                    .foregroundStyle(LedgerColors.secondary)
                Spacer()
                if showsTotals {
                    let totals = LedgerTotals(entries)
                    if totals.income > 0 {
                        Text("收入 \(Money.amount(totals.income))")
                            .foregroundStyle(LedgerColors.income)
                    }
                    if totals.expense > 0 || totals.income == 0 {
                        Text("支出 \(Money.amount(totals.expense))")
                            .foregroundStyle(LedgerColors.muted)
                    }
                }
            }
            .font(.footnote)
            .monospacedDigit()
            .padding(.top, 6)
            .padding(.bottom, 8)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            ForEach(entries) { entry in
                Button {
                    edit(entry)
                } label: {
                    EntryRow(entry: entry)
                        .padding(.vertical, 10)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var dayLabel: String {
        let calendar = LedgerDates.calendar
        switch calendar.dateComponents([.day], from: day, to: today).day {
        case 0: return "今天"
        case 1: return "昨天"
        case 2: return "前天"
        default:
            let style = Date.FormatStyle.dateTime.month(.defaultDigits).day().locale(LedgerDates.locale)
            return day.formatted(calendar.isDate(day, equalTo: today, toGranularity: .year)
                                 ? style.weekday(.wide) : style.year())
        }
    }
}

private struct EntryRow: View {
    let entry: LedgerEntry

    var body: some View {
        let color = LedgerColors.category(entry.displayCategory)
        let note = entry.note.trimmingCharacters(in: .whitespacesAndNewlines)
        HStack(spacing: 12) {
            Circle()
                .fill(color)
                .frame(width: 9, height: 9)
                .frame(width: 36, height: 36)
                .background(color.opacity(0.14), in: RoundedRectangle(cornerRadius: 11))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 5) {
                Text(note.isEmpty ? entry.displayCategory : note)
                    .font(.body)
                    .lineLimit(1)
                HStack(spacing: 5) {
                    if !note.isEmpty { Text("\(entry.displayCategory) ·") }
                    Text(entry.paymentFingerprint == nil ? "手动" : "截图识别")
                    Text("·")
                    Text(entry.date, format: .dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits).locale(LedgerDates.locale))
                }
                .font(.caption)
                .foregroundStyle(LedgerColors.muted)
                .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text((entry.isIncome ? "+" : "") + Money.amount(entry.amountInCents))
                .font(.body.weight(.medium))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .foregroundStyle(entry.isIncome ? LedgerColors.income : LedgerColors.ink)
                .accessibilityLabel("\(entry.direction.rawValue)\(Money.format(entry.amountInCents))")
        }
        .accessibilityElement(children: .combine)
    }
}
