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

struct LedgerTotals {
    private(set) var income: Int64 = 0
    private(set) var expense: Int64 = 0
    var balance: Int64 { income - expense }

    init(_ entries: [LedgerEntry]) {
        for entry in entries {
            if entry.isIncome {
                income += entry.amountInCents
            } else {
                expense += entry.amountInCents
            }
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

enum Money {
    private static let locale = Locale(identifier: "zh_CN")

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
    static let calendar = Calendar(identifier: .gregorian)
    static let locale = Locale(identifier: "zh_CN")

    static func startOfMonth(_ date: Date) -> Date {
        calendar.dateInterval(of: .month, for: date)?.start ?? date
    }

    static func movingMonth(_ date: Date, by offset: Int) -> Date {
        calendar.date(byAdding: .month, value: offset, to: startOfMonth(date)) ?? date
    }

    static func entries(_ entries: [LedgerEntry], inMonthOf date: Date) -> [LedgerEntry] {
        let start = startOfMonth(date)
        let end = movingMonth(start, by: 1)
        return entries.filter { $0.date >= start && $0.date < end }
    }
}
