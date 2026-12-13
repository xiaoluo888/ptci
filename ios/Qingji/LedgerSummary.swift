import SwiftUI

enum LedgerColors {
    static let action = Color(red: 0.05, green: 0.35, blue: 0.32)
    static let expense = Color(red: 0.74, green: 0.36, blue: 0.19)
    static let income = Color.teal
}

struct LedgerCanvas: View {
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        (colorScheme == .dark
            ? Color(red: 0.10, green: 0.11, blue: 0.11)
            : Color(red: 0.95, green: 0.96, blue: 0.94))
        .ignoresSafeArea()
    }
}

struct MonthSummaryCard: View {
    let totals: LedgerTotals
    let month: Date
    let pickMonth: () -> Void
    let showStatistics: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack(alignment: .center) {
                Button(action: pickMonth) {
                    HStack(spacing: 6) {
                        Text(month, format: .dateTime.year().month(.wide).locale(LedgerDates.locale))
                        Image(systemName: "chevron.down")
                            .font(.caption.weight(.semibold))
                    }
                    .font(.subheadline.weight(.semibold))
                }
                .accessibilityHint("打开月份选择")

                Spacer(minLength: 8)

                Button(action: showStatistics) {
                    Label("统计", systemImage: "chart.bar")
                        .font(.subheadline.weight(.medium))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(.white.opacity(0.13), in: Capsule())
                }
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 5) {
                Text("月支出")
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.8))
                Text(Money.format(totals.expense))
                    .font(.system(.largeTitle, design: .rounded, weight: .semibold))
                    .monospacedDigit()
                    .contentTransition(.numericText())
            }

            ViewThatFits(in: .horizontal) {
                HStack(spacing: 24) {
                    metric("月收入", totals.income)
                    metric("月结余", totals.balance)
                }
                VStack(alignment: .leading, spacing: 12) {
                    metric("月收入", totals.income)
                    metric("月结余", totals.balance)
                }
            }
        }
        .foregroundStyle(.white)
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(LedgerColors.action, in: RoundedRectangle(cornerRadius: 20))
    }

    private func metric(_ title: String, _ cents: Int64) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption)
                .foregroundStyle(.white.opacity(0.8))
            Text(Money.format(cents))
                .font(.system(.headline, design: .rounded))
                .monospacedDigit()
        }
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .combine)
    }
}

struct LedgerMonthPicker: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var month: Date
    @State private var selecting: Date

    init(month: Binding<Date>) {
        _month = month
        _selecting = State(initialValue: month.wrappedValue)
    }

    var body: some View {
        let year = LedgerDates.calendar.dateInterval(of: .year, for: selecting)?.start ?? selecting
        NavigationStack {
            List {
                Section {
                    ForEach(0..<12) { index in
                        let value = LedgerDates.movingMonth(year, by: index)
                        Button {
                            month = value
                            dismiss()
                        } label: {
                            HStack {
                                Text(value, format: .dateTime.month(.wide).locale(LedgerDates.locale))
                                    .foregroundStyle(.primary)
                                Spacer()
                                if value == month {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } header: {
                    HStack {
                        yearButton(offset: -12, label: "上一年", icon: "chevron.left")
                        Spacer()
                        Text(selecting, format: .dateTime.year().locale(LedgerDates.locale))
                            .font(.headline)
                        Spacer()
                        yearButton(offset: 12, label: "下一年", icon: "chevron.right")
                    }
                    .textCase(nil)
                }
            }
            .navigationTitle("选择月份")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
    }

    private func yearButton(offset: Int, label: String, icon: String) -> some View {
        Button {
            selecting = LedgerDates.movingMonth(selecting, by: offset)
        } label: {
            Image(systemName: icon)
                .frame(minWidth: 44, minHeight: 44)
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(label)
    }
}

struct LedgerStatistics: View {
    @Environment(\.dismiss) private var dismiss
    @State private var direction: EntryDirection = .expense
    let month: Date
    let entries: [LedgerEntry]

    var body: some View {
        let buckets = LedgerTotals.byCategory(entries, direction: direction)
        let total = buckets.reduce(0) { $0 + $1.cents }
        NavigationStack {
            List {
                Section {
                    Picker("收支", selection: $direction) {
                        ForEach(EntryDirection.allCases) { value in
                            Text(value.rawValue).tag(value)
                        }
                    }
                    .pickerStyle(.segmented)
                } header: {
                    Text(month, format: .dateTime.year().month(.wide).locale(LedgerDates.locale))
                }

                Section("分类统计") {
                    if buckets.isEmpty {
                        Text(direction == .expense ? "这个月没有支出" : "这个月没有收入")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(buckets) { item in
                        VStack(alignment: .leading, spacing: 7) {
                            HStack {
                                Label(item.category, systemImage: direction.icon(for: item.category))
                                Spacer()
                                Text(Money.format(item.cents))
                                    .monospacedDigit()
                            }
                            ProgressView(value: Double(item.cents), total: Double(total))
                                .tint(direction == .income ? LedgerColors.income : LedgerColors.expense)
                                .accessibilityLabel("\(item.category)占比")
                        }
                        .padding(.vertical, 4)
                    }
                }
            }
            .navigationTitle("月度统计")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
