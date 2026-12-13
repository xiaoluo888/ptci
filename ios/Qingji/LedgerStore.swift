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

    /// 后台快捷指令是另一个进程，它写盘之后本进程的 entries 还是旧的。
    /// 回到前台、或按 id 找不到记录时都要重读一次，否则「查看这笔」会静默失败。
    func reloadFromDisk() {
        guard !loadFailed else { return }
        do {
            let data = try Data(contentsOf: fileURL)
            entries = try JSONDecoder().decode([LedgerEntry].self, from: data)
                .sorted { $0.date > $1.date }
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            entries = []
        } catch {
            // 读不出来就保留内存里的账本，不要把界面清空。
        }
    }

    /// 相册核对页和快捷指令都走这里，查重只有这一套口径。
    func saveRecognized(_ payment: RecognizedPayment, allowDuplicate: Bool = false, now: Date = Date()) throws -> PaymentSaveResult {
        let date = payment.paidAt ?? now
        if !allowDuplicate, let previous = duplicate(of: payment, at: date) {
            return .duplicate(previous)
        }
        let entry = LedgerEntry(
            amountInCents: payment.cents,
            direction: payment.direction,
            category: payment.direction.normalizedCategory(payment.category),
            note: payment.merchant,
            date: date,
            paymentFingerprint: payment.identity.key
        )
        try save(entry)
        return .saved(entry)
    }

    private func duplicate(of payment: RecognizedPayment, at date: Date) -> LedgerEntry? {
        let identity = payment.identity
        if identity.timeKey != nil,
           let exact = entries.first(where: { $0.paymentFingerprint == identity.key }) {
            return exact
        }
        // 没有确切交易时间（页面没写、模型没认出来）时退化成 30 分钟窗口；
        // 认过的记录才参与比对，手工记的账不背这个锅。
        guard !identity.merchant.isEmpty else { return nil }
        return entries.first { entry in
            guard let fingerprint = entry.paymentFingerprint, !fingerprint.isEmpty,
                  entry.direction == payment.direction,
                  entry.amountInCents == payment.cents,
                  (entry.displayCategory == "退款") == (payment.category == "退款") else { return false }
            return PaymentIdentity.normalize(entry.note) == identity.merchant
                && abs(entry.date.timeIntervalSince(date)) <= 30 * 60
        }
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
