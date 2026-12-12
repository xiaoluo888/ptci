import AppIntents
import Combine
import CryptoKit
import Foundation
import SwiftUI

@MainActor
final class PaymentInbox: ObservableObject {
    static let shared = PaymentInbox()
    @Published var pending: PaymentDraft?
    @Published var entryToOpen: UUID?
}

@available(iOS 18.0, *)
struct RecognizePaymentIntent: ProgressReportingIntent {
    static let title: LocalizedStringResource = "识别支付截图"
    static let description = IntentDescription("识别实付金额，在后台记账并显示结果。")
    static let openAppWhenRun = false

    @available(iOS 26.0, *)
    static let supportedModes: IntentModes = .background

    @Parameter(title: "截图", supportedContentTypes: [.image], inputConnectionBehavior: .connectToPreviousIntentResult)
    var screenshot: IntentFile

    static var parameterSummary: some ParameterSummary {
        Summary("识别支付截图 \(\.$screenshot)")
    }

    func perform() async throws -> some IntentResult & ReturnsValue<String> {
        progress.totalUnitCount = 3
        progress.localizedDescription = "正在识别账单"
        progress.completedUnitCount = 1
        let data = screenshot.data
        let draft = try await DeepSeekPaymentRecognition.recognize(data)
        try Task.checkCancellation()
        guard let cents = draft.amountInCents else { throw PaymentShortcutError.amountNotRecognized }
        progress.completedUnitCount = 2
        let receiptIdentity = draft.paidAt.flatMap { date in
            draft.merchant.isEmpty ? nil : "\(Int64(date.timeIntervalSince1970))|\(cents)|\(draft.merchant)"
        }
        let fingerprint = SHA256.hash(data: receiptIdentity.map { Data($0.utf8) } ?? data)
            .map { String(format: "%02x", $0) }.joined()
        let now = Date()
        let save: (Bool) async throws -> PaymentSaveResult = { allowDuplicate in
            try Task.checkCancellation()
            do {
                return try await LedgerStore.shared.saveRecognizedPayment(
                    cents: cents,
                    merchant: draft.merchant,
                    paidAt: draft.paidAt,
                    fingerprint: fingerprint,
                    hasReceiptIdentity: receiptIdentity != nil,
                    allowDuplicate: allowDuplicate,
                    now: now
                )
            } catch {
                throw PaymentShortcutError.saveFailed
            }
        }
        let result = try await save(false)
        progress.completedUnitCount = 3

        let entry: LedgerEntry
        if case .duplicate(let previous) = result {
            guard try await showCard(
                PaymentShortcutCard(entry: previous, duplicate: true),
                dialog: "这笔支出可能已记过。要再记一笔吗？",
                primary: "仍要记一笔",
                secondary: "跳过"
            ) else {
                return .result(value: "已跳过重复支出")
            }
            entry = try await save(true).entry
        } else {
            entry = result.entry
        }

        let message = "已记支出 \(Money.format(entry.amountInCents))"
        let card = PaymentShortcutCard(entry: entry, duplicate: false)
        if #available(iOS 18.2, *) {
            let shouldOpen = try? await showCard(card, dialog: "已记账", primary: "查看这笔", secondary: "知道了")
            if shouldOpen == true {
                return .result(value: message, opensIntent: OpenRecordedPaymentIntent(id: entry.id))
            }
        } else {
            _ = try? await showCard(
                card,
                dialog: "已记账",
                primary: "知道了",
                secondary: "关闭"
            )
        }
        return .result(value: message)
    }

    private func showCard(
        _ card: PaymentShortcutCard,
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
        PaymentInbox.shared.entryToOpen = UUID(uuidString: entryID)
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
                Text(entry.note.isEmpty ? "支出" : entry.note)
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
        case .amountNotRecognized: "轻记没认出实付金额。请停在支付成功页或账单详情页重试。"
        case .saveFailed: "轻记暂时无法写入账本。"
        }
    }
}
