import SwiftUI

private extension Color {
    init(rgb: Int) {
        self.init(red: Double(rgb >> 16 & 255) / 255,
                  green: Double(rgb >> 8 & 255) / 255,
                  blue: Double(rgb & 255) / 255)
    }

    static func adaptive(_ light: Int, _ dark: Int) -> Color {
        Color(uiColor: UIColor { traits in
            UIColor(Color(rgb: traits.userInterfaceStyle == .dark ? dark : light))
        })
    }
}

enum LedgerColors {
    static let paper = Color.adaptive(0xFAF9F6, 0x191A19)
    static let surface = Color.adaptive(0xFFFFFF, 0x262726)
    static let ink = Color.adaptive(0x1A1917, 0xFAF9F6)
    static let secondary = Color.adaptive(0x6B665D, 0xC2BEB5)
    static let muted = Color.adaptive(0x777168, 0xB2ADA4)
    static let line = Color.adaptive(0xECE8E0, 0x3C3D3B)
    static let track = Color.adaptive(0xF4F1EA, 0x333532)
    static let action = Color.adaptive(0x2F6A54, 0x88CAA9)
    static let expense = Color.adaptive(0xAC4934, 0xDF997F)
    static let income = Color.adaptive(0x2F7A5B, 0x87CAB0)

    // 图例、圆环和明细使用同一组 Android 分类色。
    private static let palette = [
        "餐饮": 0xC97B5A, "交通": 0x5B8FA8, "购物": 0xB0889E, "日用": 0x8A9A6B,
        "娱乐": 0xC9A24B, "医疗": 0x7E9E8E, "居住": 0x7A7FA6, "通讯": 0xA08C7A,
        "教育": 0x6E8B9E, "人情": 0xC77B7B, "工资": 0x3F7D64, "奖金": 0x4A7FA8,
        "报销": 0x8087B0, "退款": 0x96A86B, "红包": 0xC0573F, "转账": 0x4E8C9E, "投资": 0xB98A3F
    ]

    static func category(_ name: String) -> Color {
        Color(rgb: palette[name] ?? 0xB4B0A6)
    }
}

extension LedgerPeriod {
    func dateLabel(for date: Date) -> String {
        let day = Date.FormatStyle.dateTime.month(.defaultDigits).day().locale(LedgerDates.locale)
        switch self {
        case .today:
            return date.formatted(day.weekday(.abbreviated))
        case .week:
            let week = range(containing: date)
            return "\(week.lowerBound.formatted(day)) – \(week.upperBound.addingTimeInterval(-1).formatted(day))"
        case .month:
            return date.formatted(.dateTime.year().month(.wide).locale(LedgerDates.locale))
        }
    }
}

struct LedgerSummary: View {
    let totals: LedgerTotals
    @Binding var period: LedgerPeriod
    let historicalMonth: String?
    let pickMonth: () -> Void
    let returnToCurrent: () -> Void
    @ScaledMetric(relativeTo: .largeTitle) private var amountSize = 40

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button(action: pickMonth) {
                HStack(spacing: 5) {
                    Text("\(historicalMonth ?? period.rawValue)支出")
                    Image(systemName: "chevron.down").font(.caption2)
                }
                .font(.subheadline)
                .foregroundStyle(LedgerColors.secondary)
            }
            .buttonStyle(.plain)
            .accessibilityHint("选择账单月份")

            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(Money.currencySymbol).font(.system(size: amountSize * 0.51))
                Text(Money.amount(totals.expense))
                    .font(.system(size: amountSize, weight: .medium))
                    .tracking(-1)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.45)
                    .contentTransition(.numericText())
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Money.format(totals.expense))

            HStack(spacing: 10) {
                Text("\(totals.expenseCount) 笔")
                if totals.income > 0 {
                    Text("·  收入")
                    Text(Money.amount(totals.income))
                        .foregroundStyle(LedgerColors.income)
                        .monospacedDigit()
                }
            }
            .foregroundStyle(LedgerColors.muted)
            .font(.footnote)

            HStack(spacing: 0) {
                if historicalMonth != nil {
                    Button("回到本月", action: returnToCurrent)
                        .frame(maxWidth: .infinity, minHeight: 36)
                } else {
                    ForEach(LedgerPeriod.allCases, id: \.self) { item in
                        let selected = period == item
                        Button {
                            period = item
                        } label: {
                            Text(item.rawValue)
                                .fontWeight(selected ? .medium : .regular)
                                .foregroundStyle(selected ? LedgerColors.ink : LedgerColors.secondary)
                                .frame(maxWidth: .infinity, minHeight: 36)
                                .background(selected ? LedgerColors.surface : .clear,
                                            in: RoundedRectangle(cornerRadius: 9))
                                .contentShape(Rectangle())
                        }
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
            }
            .buttonStyle(.plain)
            .font(.subheadline)
            .padding(3)
            .background(LedgerColors.track, in: RoundedRectangle(cornerRadius: 12))
            .padding(.top, 10)
        }
    }
}

struct ExpenseBreakdown: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let breakdown: ExpenseShares

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("分类占比")
                .font(.footnote)
                .foregroundStyle(LedgerColors.muted)
                .accessibilityAddTraits(.isHeader)
            let layout = typeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(spacing: 16))
                : AnyLayout(HStackLayout(spacing: 20))
            layout {
                ring
                VStack(spacing: 0) {
                    ForEach(breakdown.slices) { item in
                        HStack(spacing: 8) {
                            Circle().fill(LedgerColors.category(item.category))
                                .frame(width: 8, height: 8)
                            Text(item.category)
                                .font(.subheadline)
                                .foregroundStyle(LedgerColors.secondary)
                            Spacer(minLength: 4)
                            Text("\(item.percent)%")
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(LedgerColors.muted)
                        }
                        .frame(minHeight: 30)
                        .accessibilityElement(children: .combine)
                    }
                }
            }
        }
        .padding(20)
        .background(LedgerColors.surface, in: RoundedRectangle(cornerRadius: 20))
    }

    private var ring: some View {
        Canvas { context, size in
            let diameter = min(size.width, size.height)
            let stroke = diameter * 13 / 112
            let center = CGPoint(x: size.width / 2, y: size.height / 2)
            let radius = (diameter - stroke) / 2
            let track = Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius,
                                               width: 2 * radius, height: 2 * radius))
            context.stroke(track, with: .color(LedgerColors.track), lineWidth: stroke)
            var start = -90.0
            for slice in breakdown.slices {
                let sweep = slice.fraction * 360
                let gap = breakdown.slices.count > 1 ? min(2.6, sweep / 2) : 0
                var arc = Path()
                arc.addArc(center: center, radius: radius,
                           startAngle: .degrees(start + gap / 2),
                           endAngle: .degrees(start + sweep - gap / 2), clockwise: false)
                context.stroke(arc, with: .color(LedgerColors.category(slice.category)), lineWidth: stroke)
                start += sweep
            }
        }
        .frame(width: 124, height: 124)
        .overlay {
            VStack(spacing: 4) {
                Text(Money.compact(breakdown.total))
                    .font(.headline.weight(.medium))
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.55)
                Text("合计").font(.caption).foregroundStyle(LedgerColors.muted)
            }
            .frame(width: 86)
            .dynamicTypeSize(...DynamicTypeSize.xLarge)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("合计\(Money.format(breakdown.total))")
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
    let dateLabel: String
    let periodName: String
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
                    Text(dateLabel)
                }

                Section("收支概览") {
                    let totals = LedgerTotals(entries)
                    LabeledContent("支出", value: Money.format(totals.expense))
                    LabeledContent("收入", value: Money.format(totals.income))
                    LabeledContent("结余", value: Money.format(totals.balance))
                }

                Section("分类统计") {
                    if buckets.isEmpty {
                        Text("\(periodName)没有\(direction.rawValue)")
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
            .navigationTitle("\(periodName)统计")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
