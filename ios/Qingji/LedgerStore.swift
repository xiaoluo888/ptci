import Combine
import Foundation

enum PaymentSaveResult {
    case saved(LedgerEntry)
    case duplicate(LedgerEntry)

    var entry: LedgerEntry {
        switch self {
        case .saved(let entry), .duplicate(let entry): entry
        }
    }
}

@MainActor
final class LedgerStore: ObservableObject {
    static let shared = LedgerStore()

    @Published private(set) var entries: [LedgerEntry] = []
    private(set) var loadFailed = false
    private let fileURL: URL

    init(fileURL: URL = URL.applicationSupportDirectory.appending(path: "Qingji/ledger.json")) {
        self.fileURL = fileURL
        do {
            let data = try Data(contentsOf: fileURL)
            entries = try JSONDecoder().decode([LedgerEntry].self, from: data)
                .sorted { $0.date > $1.date }
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            // 首次打开时还没有账本文件。
        } catch {
            loadFailed = true
        }
    }

    func save(_ entry: LedgerEntry) throws {
        try persist(entries.filter { $0.id != entry.id } + [entry])
    }

    func remove(_ id: UUID) throws {
        try persist(entries.filter { $0.id != id })
    }

    func saveRecognizedPayment(cents: Int64, merchant: String, paidAt: Date?, direction: EntryDirection,
                               category: String, fingerprint: String, hasReceiptIdentity: Bool, allowDuplicate: Bool = false,
                               now: Date = Date()) throws -> PaymentSaveResult {
        let prefix = hasReceiptIdentity ? "receipt:" : "screenshot:"
        let key = prefix + fingerprint
        let date = paidAt ?? now
        if !allowDuplicate {
            if let previous = entries.first(where: { $0.direction == direction && $0.paymentFingerprint == key }) {
                return .duplicate(previous)
            }
            // 缺少支付时间时，重复截屏的状态栏仍会变化。对近期、同商户、同金额的记录只给提示。
            if !merchant.isEmpty, let previous = entries.first(where: {
                guard let previousKey = $0.paymentFingerprint else { return false }
                return $0.direction == direction && $0.amountInCents == cents && $0.note == merchant
                    && ($0.category == "退款") == (category == "退款")
                    && (!hasReceiptIdentity || previousKey.hasPrefix("screenshot:"))
                    && abs($0.date.timeIntervalSince(date)) <= 90
            }) {
                return .duplicate(previous)
            }
        }
        let entry = LedgerEntry(
            amountInCents: cents,
            direction: direction,
            category: direction.normalizedCategory(category),
            note: merchant,
            date: date,
            paymentFingerprint: key
        )
        try save(entry)
        return .saved(entry)
    }

    private func persist(_ entries: [LedgerEntry]) throws {
        guard !loadFailed else { throw CocoaError(.fileWriteUnknown) }
        let updated = entries.sorted { $0.date > $1.date }
        let data = try JSONEncoder().encode(updated)
        try FileManager.default.createDirectory(
            at: fileURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: fileURL, options: .atomic)
        self.entries = updated
    }
}
