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
    /// 整份读不出来、连备份都没成功时才为 true，此时禁止写入，免得覆盖掉仅存的原始数据。
    @Published private(set) var loadFailed = false
    /// 整份读不出来时，原文件被改名到这里；界面可以据此告诉用户数据还在。
    @Published private(set) var recoveredBackup: URL?

    private let fileURL: URL

    init(fileURL: URL = URL.applicationSupportDirectory.appending(path: "Qingji/ledger.json")) {
        self.fileURL = fileURL
        reloadFromDisk()
    }

    func save(_ entry: LedgerEntry) throws {
        try mutate { current in
            current.removeAll { $0.id == entry.id }
            current.append(entry)
        }
    }

    func remove(_ id: UUID) throws {
        try mutate { current in current.removeAll { $0.id == id } }
    }

    /// 快捷指令跑在另一个进程里，它写盘之后本进程的 entries 还是旧的。
    /// 回到前台、或按 id 找不到记录时都要重读一次，否则「查看这笔」会静默失败。
    func reloadFromDisk() {
        do {
            entries = try readEntries().sorted { $0.date > $1.date }
            loadFailed = false
        } catch {
            quarantineUnreadableFile()
        }
    }

    /// 相册核对页和快捷指令都走这里，查重只有这一套口径。
    /// - Parameter date: 入账日期。用户在核对页改过日期时传改后的值；
    ///   不传则用截图上的交易时间，再没有才用 `now`。查重身份始终按截图时间算。
    func saveRecognized(_ payment: RecognizedPayment, date: Date? = nil,
                        allowDuplicate: Bool = false, now: Date = Date()) throws -> PaymentSaveResult {
        // 查重必须看磁盘上最新的账本，否则别的进程刚记的那笔查不出来。
        if !loadFailed { reloadFromDisk() }
        let receiptDate = payment.paidAt
        let bookedDate = date ?? receiptDate ?? now
        if !allowDuplicate, let previous = duplicate(of: payment, at: receiptDate ?? bookedDate) {
            return .duplicate(previous)
        }
        let entry = LedgerEntry(
            amountInCents: payment.cents,
            direction: payment.direction,
            category: payment.direction.normalizedCategory(payment.category),
            note: payment.merchant,
            date: bookedDate,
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

    /// 写盘的唯一出口：先读磁盘，再在最新内容上应用本次意图。
    /// 直接拿内存里的数组覆盖，会抹掉另一个进程（快捷指令）刚写进去的记录。
    private func mutate(_ change: (inout [LedgerEntry]) -> Void) throws {
        guard !loadFailed else { throw CocoaError(.fileWriteUnknown) }
        var latest: [LedgerEntry]
        do {
            latest = try readEntries()
        } catch {
            quarantineUnreadableFile()
            throw CocoaError(.fileWriteUnknown)
        }
        change(&latest)
        try write(latest)
    }

    private func write(_ entries: [LedgerEntry]) throws {
        let updated = entries.sorted { $0.date > $1.date }
        let data = try JSONEncoder().encode(updated)
        try FileManager.default.createDirectory(
            at: fileURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: fileURL, options: .atomic)
        self.entries = updated
    }

    private func readEntries() throws -> [LedgerEntry] {
        let data: Data
        do {
            data = try Data(contentsOf: fileURL)
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return []
        }
        // 单条记录坏掉只丢那一条，不该让整本账打不开。
        guard let rows = try? JSONDecoder().decode([LossyEntry].self, from: data) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return rows.compactMap(\.value)
    }

    /// 整份读不出来：原文件改名留底，再从空账本继续。
    /// 直接锁死读写等于让这台设备再也记不了账，而数据其实还躺在文件里。
    private func quarantineUnreadableFile() {
        let backup = fileURL.deletingLastPathComponent()
            .appending(path: "ledger-corrupt-\(UUID().uuidString.prefix(8)).json")
        if (try? FileManager.default.moveItem(at: fileURL, to: backup)) != nil {
            recoveredBackup = backup
            entries = []
            loadFailed = false
        } else {
            entries = []
            loadFailed = true
        }
    }

    /// 单条解码失败不牵连整本账。
    private struct LossyEntry: Decodable {
        let value: LedgerEntry?

        init(from decoder: Decoder) throws {
            value = try? LedgerEntry(from: decoder)
        }
    }
}
