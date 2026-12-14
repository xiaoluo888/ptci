import Foundation

enum EntryDirection: String, CaseIterable, Identifiable {
    case expense = "支出"
    case income = "收入"

    var id: Self { self }

    var categories: [String] {
        switch self {
        case .expense: ["餐饮", "交通", "购物", "日用", "娱乐", "医疗", "居住", "通讯", "教育", "人情", "其他"]
        case .income: ["工资", "奖金", "报销", "退款", "红包", "转账", "投资", "其他"]
        }
    }

    func normalizedCategory(_ name: String?) -> String {
        let value = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if self == .expense && value == "住房" { return "居住" }
        return categories.contains(value) ? value : "其他"
    }

    func icon(for category: String) -> String {
        switch category {
        case "餐饮": "fork.knife"
        case "交通": "tram"
        case "购物": "bag"
        case "日用": "basket"
        case "居住", "住房": "house"
        case "娱乐": "gamecontroller"
        case "医疗": "cross.case"
        case "通讯": "phone"
        case "教育": "book"
        case "人情", "红包": "gift"
        case "工资": "briefcase"
        case "奖金": "gift"
        case "报销": "receipt"
        case "投资": "chart.line.uptrend.xyaxis"
        case "转账", "退款": "arrow.left.arrow.right"
        default: self == .income ? "arrow.down.left" : "arrow.up.right"
        }
    }
}

struct LedgerEntry: Codable, Identifiable {
    let id: UUID
    let amountInCents: Int64
    let isIncome: Bool
    let category: String
    let note: String
    let date: Date
    let paymentFingerprint: String?

    init(id: UUID = UUID(), amountInCents: Int64, direction: EntryDirection, category: String, note: String,
         date: Date, paymentFingerprint: String? = nil) {
        self.id = id
        self.amountInCents = amountInCents
        self.isIncome = direction == .income
        self.category = category
        self.note = note
        self.date = date
        self.paymentFingerprint = paymentFingerprint
    }

    func matches(_ search: String) -> Bool {
        category.localizedStandardContains(search) || displayCategory.localizedStandardContains(search)
            || note.localizedStandardContains(search)
    }

    var direction: EntryDirection { isIncome ? .income : .expense }
    var displayCategory: String { direction.normalizedCategory(category) }
}

/// 一笔识别出来的交易。
struct RecognizedPayment {
    let cents: Int64
    let direction: EntryDirection
    let category: String
    let merchant: String
    let paidAt: Date?

    var identity: PaymentIdentity {
        PaymentIdentity(direction: direction, cents: cents, merchant: merchant, paidAt: paidAt)
    }
}

/// 查重的唯一口径：方向 + 金额 + 归一后的商户 + 截图上的交易时间（见 agents.md）。
/// 不要用「记录时刻」冒充交易时间——同一笔被识别两次，算出来的身份必须一样。
struct PaymentIdentity: Equatable {
    let direction: EntryDirection
    let cents: Int64
    let merchant: String
    let timeKey: String?

    init(direction: EntryDirection, cents: Int64, merchant: String, paidAt: Date?) {
        self.direction = direction
        self.cents = cents
        self.merchant = Self.normalize(merchant)
        self.timeKey = paidAt.map(Self.timeKey(for:))
    }

    var key: String {
        "\(direction.rawValue)|\(cents)|\(merchant)|\(timeKey ?? "-")"
    }

    /// 商户归一：去掉空白与标点、「麦当劳（万象城店）」和「麦当劳 万象城店」要算同一家。
    static func normalize(_ merchant: String) -> String {
        var kept = String.UnicodeScalarView()
        for scalar in merchant.unicodeScalars
        where !CharacterSet.whitespacesAndNewlines.contains(scalar) && !punctuation.contains(scalar) {
            kept.append(scalar)
        }
        return String(String(kept).lowercased().prefix(24))
    }

    /// 分钟级时间键：识别出的秒数会有抖动，不同模型给出的秒也未必一致。
    static func timeKey(for date: Date) -> String {
        let parts = LedgerDates.calendar.dateComponents([.year, .month, .day, .hour, .minute], from: date)
        return String(format: "%04d%02d%02d%02d%02d",
                      parts.year ?? 0, parts.month ?? 0, parts.day ?? 0, parts.hour ?? 0, parts.minute ?? 0)
    }

    private static let punctuation = CharacterSet(charactersIn: "·.,，。;；:：!！?？、()（）[]【】{}<>《》\"'“”‘’-—_/\\|+&@#*~")
}

struct LedgerTotals {
    private(set) var income: Int64 = 0
    private(set) var expense: Int64 = 0
    private(set) var expenseCount = 0
    var balance: Int64 { income - expense }

    init(_ entries: [LedgerEntry]) {
        for entry in entries { add(entry) }
    }

    private mutating func add(_ entry: LedgerEntry) {
        if entry.isIncome {
            income += entry.amountInCents
        } else {
            expense += entry.amountInCents
            expenseCount += 1
        }
    }

    struct CategoryTotal: Identifiable {
        let category: String
        let cents: Int64
        var id: String { category }
    }

    static func byCategory(_ entries: [LedgerEntry], direction: EntryDirection) -> [CategoryTotal] {
        let matching = entries.filter { $0.direction == direction }
        return Dictionary(grouping: matching, by: \.displayCategory)
            .map { category, records in
                CategoryTotal(category: category, cents: records.reduce(0) { $0 + $1.amountInCents })
            }
            .sorted {
                $0.cents == $1.cents ? $0.category.localizedCompare($1.category) == .orderedAscending : $0.cents > $1.cents
            }
    }
}

enum LedgerPeriod: String, CaseIterable {
    case today = "今日"
    case week = "本周"
    case month = "本月"

    func range(containing date: Date) -> Range<Date> {
        let calendar = LedgerDates.calendar
        let component: Calendar.Component = switch self {
        case .today: .day
        case .week: .weekOfYear
        case .month: .month
        }
        // 右边界不计入本期，避免次日零点的账目被重复统计。
        guard let interval = calendar.dateInterval(of: component, for: date) else { return date..<date }
        return interval.start..<interval.end
    }
}

struct LedgerOverview {
    let entries: [LedgerEntry]
    let totals: LedgerTotals
    let breakdown: ExpenseShares

    init(_ all: [LedgerEntry], date: Date, selected: LedgerPeriod) {
        // 从完整账本取本周，月初可能还包含上月甚至上年的交易。
        let range = selected.range(containing: date)
        entries = all.filter { range.contains($0.date) }
        totals = LedgerTotals(entries)
        breakdown = ExpenseShares(entries)
    }
}

struct ExpenseShares {
    struct Slice: Identifiable {
        let category: String
        let fraction: Double
        let percent: Int
        var id: String { category }
    }

    let total: Int64
    let slices: [Slice]

    init(_ entries: [LedgerEntry]) {
        let groups = LedgerTotals.byCategory(entries, direction: .expense)
        let sum = groups.reduce(Int64(0)) { $0 + $1.cents }
        total = sum
        // 与 Android 一致，前五类按全部支出计算占比，剩余部分保留底色。
        slices = sum > 0 ? groups.prefix(5).map {
            Slice(category: $0.category, fraction: Double($0.cents) / Double(sum),
                  percent: Int(sum.dividingFullWidth($0.cents.multipliedFullWidth(by: 100)).quotient))
        } : []
    }
}

enum Money {
    private static let locale = Locale(identifier: "zh_CN")
    static let currencySymbol = locale.currencySymbol ?? "CNY"

    static func amount(_ cents: Int64) -> String {
        (Decimal(cents) / 100).formatted(.number.locale(locale).precision(.fractionLength(2)))
    }

    static func compact(_ cents: Int64) -> String {
        if cents >= 1_000_000 {
            return (Decimal(cents) / 1_000_000).formatted(.number.locale(locale).precision(.fractionLength(1))) + "万"
        }
        if cents < 10_000 { return amount(cents) }
        return (Decimal(cents) / 100).formatted(.number.locale(locale).precision(.fractionLength(0...2)))
    }

    static func format(_ cents: Int64) -> String {
        (Decimal(cents) / 100).formatted(.currency(code: "CNY").locale(locale))
    }

    static func editableAmount(_ cents: Int64) -> String {
        (Decimal(cents) / 100).formatted(.number.locale(Locale(identifier: "en_US_POSIX")).grouping(.never))
    }

    static func parse(_ input: String) -> Int64? {
        let normalized = input.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "。", with: ".")
            .replacingOccurrences(of: ",", with: ".")
        let parts = normalized.split(separator: ".", omittingEmptySubsequences: false)
        let whole = parts.first ?? ""
        let fraction = parts.count == 2 ? parts[1] : ""
        guard parts.count <= 2, whole.count <= 7, fraction.count <= 2,
              (whole + fraction).utf8.allSatisfy({ (48...57).contains($0) }) else {
            return nil
        }
        let cents = (Int64(whole) ?? 0) * 100 + (Int64(fraction) ?? 0) * (fraction.count == 1 ? 10 : 1)
        return cents > 0 ? cents : nil
    }
}

enum LedgerDates {
    static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.firstWeekday = 2 // 与 Android 一致，本地时间周一零点起算。
        return calendar
    }
    static let locale = Locale(identifier: "zh_CN")

    static func startOfMonth(_ date: Date) -> Date {
        LedgerPeriod.month.range(containing: date).lowerBound
    }

    static func movingMonth(_ date: Date, by offset: Int) -> Date {
        calendar.date(byAdding: .month, value: offset, to: startOfMonth(date)) ?? date
    }
}
