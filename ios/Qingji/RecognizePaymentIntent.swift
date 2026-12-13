import AppIntents
import Combine
import Foundation
import SwiftUI

@MainActor
final class PaymentInbox: ObservableObject {
    static let shared = PaymentInbox()
    @Published var pending: PaymentDraft?
    @Published var entryToOpen: UUID?

    /// 快捷指令可能跑在后台进程里，内存里的 entryToOpen 递不到前台。
    /// 所以再落一份到 UserDefaults，启动/回前台时按 id 去查。
    private static let storedKey = "pendingEntryToOpen"

    var pendingEntryID: UUID? {
        if let entryToOpen { return entryToOpen }
        return UserDefaults.standard.string(forKey: Self.storedKey).flatMap(UUID.init(uuidString:))
    }

    func requestOpen(_ id: UUID) {
        entryToOpen = id
        UserDefaults.standard.set(id.uuidString, forKey: Self.storedKey)
    }

    func clearPendingEntry(_ id: UUID) {
        if entryToOpen == id { entryToOpen = nil }
        if UserDefaults.standard.string(forKey: Self.storedKey) == id.uuidString {
            UserDefaults.standard.removeObject(forKey: Self.storedKey)
        }
    }
}

@available(iOS 18.0, *)
struct RecognizePaymentIntent: ProgressReportingIntent {
    static let title: LocalizedStringResource = "识别支付截图"
    static let description = IntentDescription("识别交易金额、方向和分类，在后台记账并显示结果。")
    static let openAppWhenRun = false

    @available(iOS 26.0, *)
    static let supportedModes: IntentModes = .background

    @Parameter(title: "截图", supportedContentTypes: [.image], inputConnectionBehavior: .connectToPreviousIntentResult)
    var screenshot: IntentFile

    static var parameterSummary: some ParameterSummary {
        Summary("识别支付截图 \(\.$screenshot)")
    }

    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog & ShowsSnippetView {
        progress.totalUnitCount = 3
        progress.localizedDescription = "正在识别账单"
        progress.completedUnitCount = 1
        defer { progress.completedUnitCount = 3 }
        let data = screenshot.data
        let draft = try await PaymentRecognition.recognize(data)
        try Task.checkCancellation()
        if draft.kind == .internalTransfer {
            let message = draft.internalTransferMessage
            return .result(value: message, dialog: "\(message)", view: Text(message).padding(12))
        }
        guard let direction = draft.kind.direction, let cents = draft.amountInCents else {
            throw PaymentShortcutError.amountNotRecognized
        }
        progress.completedUnitCount = 2
        let now = Date()
        let payment = RecognizedPayment(cents: cents, direction: direction, category: draft.category,
                                        merchant: draft.merchant, paidAt: draft.paidAt)
        let save: (Bool) async throws -> PaymentSaveResult = { allowDuplicate in
            try Task.checkCancellation()
            do {
                return try await LedgerStore.shared.saveRecognized(payment, allowDuplicate: allowDuplicate, now: now)
            } catch {
                throw PaymentShortcutError.saveFailed
            }
        }
        let result = try await save(false)

        let entry: LedgerEntry
        if case .duplicate(let previous) = result {
            let confirmed = (try? await showCard(
                PaymentShortcutCard(entry: previous, duplicate: true),
                dialog: "这笔交易可能已记过。要再记一笔吗？",
                primary: "仍然记一笔",
                secondary: "跳过"
            )) ?? false
            guard confirmed else {
                // 用户没表态或按了「跳过」，按不记录处理。
                return .result(value: "已跳过重复记录", dialog: "已跳过重复记录")
            }
            entry = try await save(true).entry
        } else {
            entry = result.entry
        }

        let directionLabel = entry.displayCategory == "退款" ? "退款" : entry.direction.rawValue
        let message = "已记\(directionLabel) \(Money.format(entry.amountInCents)) · \(entry.displayCategory)"
        let card = PaymentShortcutCard(entry: entry, duplicate: false)
        if #available(iOS 18.2, *) {
            let viewedCard = try? await showCard(card, dialog: "已记账", primary: "查看这笔", secondary: "知道了")
            if viewedCard == true {
                var opened = IntentResultContainer.result(
                    value: message, opensIntent: OpenRecordedPaymentIntent(id: entry.id), dialog: "\(message)", view: EmptyView()
                )
                opened.dialog = nil
                return opened
            }
            if viewedCard == nil {
                // 系统没展示交互卡片（辅助触控等），把结果交给快捷指令展示。
                return .result(value: message, dialog: "\(message)", view: card)
            }
        } else {
            _ = try? await showCard(card, dialog: "已记账", primary: "知道了", secondary: "关闭")
        }
        var completed = IntentResultContainer.result(
            value: message, dialog: "\(message)", view: EmptyView()
        )
        completed.dialog = nil
        return completed
    }

    private func showCard(
        _ card: some View,
        dialog: IntentDialog,
        primary: LocalizedStringResource,
        secondary: LocalizedStringResource
    ) async throws -> Bool {
        if #available(iOS 26.0, *) {
            let action = IntentChoiceOption(title: primary)
            return try await requestChoice(
                between: [IntentChoiceOption(title: secondary), action],
                dialog: dialog
            ) { card } == action
        }
        try await requestConfirmation(
            actionName: .custom(acceptLabel: primary, acceptAlternatives: [],
                                denyLabel: secondary, denyAlternatives: []),
            dialog: dialog,
            showDialogAsPrompt: false
        ) { card }
        return true
    }
}

@available(iOS 18.2, *)
struct OpenRecordedPaymentIntent: AppIntent {
    static let title: LocalizedStringResource = "打开轻记记录"
    static let isDiscoverable = false
    static let openAppWhenRun = true

    @available(iOS 26.0, *)
    static let supportedModes: IntentModes = .foreground

    @Parameter(title: "记录")
    var entryID: String

    init() {}

    init(id: UUID) {
        entryID = id.uuidString
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        PaymentInbox.shared.requestOpen(UUID(uuidString: entryID) ?? UUID())
        return .result()
    }
}

private struct PaymentShortcutCard: View {
    let entry: LedgerEntry
    let duplicate: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(
                duplicate ? "可能已记过这笔" : "已记账",
                systemImage: duplicate ? "doc.on.doc.fill" : "checkmark.circle.fill"
            )
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(duplicate ? Color.orange : Color.teal)

            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(entry.note.isEmpty ? entry.direction.rawValue : entry.note)
                    .font(.headline)
                    .lineLimit(2)
                Spacer()
                Text(Money.format(entry.amountInCents))
                    .font(.headline.monospacedDigit())
                    .fixedSize()
            }
            Text(entry.date, format: .dateTime.month().day().hour().minute())
                .font(.footnote)
                .foregroundStyle(.secondary)
            Label(entry.displayCategory, systemImage: entry.direction.icon(for: entry.displayCategory))
                .font(.footnote)
                .foregroundStyle(.secondary)
            if duplicate {
                Text("请选择跳过，或确认后再记一笔。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private enum PaymentShortcutError: LocalizedError {
    case amountNotRecognized
    case saveFailed

    var errorDescription: String? {
        switch self {
        case .amountNotRecognized: "轻记没能确认交易金额或收支方向。请打开已完成的支付、收款或退款详情再试。"
        case .saveFailed: "轻记暂时无法写入账本。"
        }
    }
}
