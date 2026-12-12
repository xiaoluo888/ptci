import Foundation

@main
struct PaymentRecognitionTests {
    @MainActor
    static func main() throws {
        func decode(_ contents: String, finishReason: String = "stop") throws -> PaymentDraft {
            let response = ["choices": [["finish_reason": finishReason, "message": ["content": contents]]]]
            return try DeepSeekPaymentRecognition.decode(JSONSerialization.data(withJSONObject: response))
        }

        let recognized = try decode(#"{"amount_cents":442,"merchant":"示例菜场","paid_at":"2026-12-10 20:37:56"}"#)
        precondition(recognized.amountInCents == 442 && recognized.merchant == "示例菜场" && recognized.paidAt != nil)
        let unknown = try decode(#"{"amount_cents":null,"merchant":null,"paid_at":null}"#)
        precondition(unknown.amountInCents == nil)
        let invalid = try decode(#"{"amount_cents":-42,"merchant":null,"paid_at":"2026-02-30 20:37:56"}"#)
        precondition(invalid.amountInCents == nil && invalid.paidAt == nil)
        precondition((try? decode(#"{"amount_cents":"442"}"#)) == nil)
        precondition((try? decode(#"{"amount_cents":442}"#, finishReason: "length")) == nil)

        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appending(path: "ledger.json")
        let legacy = #"[{"id":"00000000-0000-0000-0000-000000000001","amountInCents":123,"isIncome":false,"category":"其他","note":"","date":0}]"#
        try Data(legacy.utf8).write(to: url)

        let store = LedgerStore(fileURL: url)
        precondition(store.entries.count == 1 && !store.loadFailed)
        let first = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                    fingerprint: "receipt-one", hasReceiptIdentity: true)
        let duplicate = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                        fingerprint: "receipt-one", hasReceiptIdentity: true)
        let distinct = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                       fingerprint: "receipt-two", hasReceiptIdentity: true)
        guard case .saved(let firstEntry) = first, case .duplicate(let previousEntry) = duplicate,
              case .saved = distinct else { preconditionFailure("Unexpected save outcome") }
        precondition(firstEntry.id == previousEntry.id && store.entries.count == 3)
        let forced = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                     fingerprint: "receipt-one", hasReceiptIdentity: true, allowDuplicate: true)
        guard case .saved(let newEntry) = forced else { preconditionFailure("Confirmed duplicate was skipped") }
        precondition(newEntry.id != firstEntry.id)
        let restarted = LedgerStore(fileURL: url)
        precondition(restarted.entries.count == 4 && restarted.entries.first?.date == recognized.paidAt)

        let recent = Date()
        let captured = try store.saveRecognizedPayment(cents: 8750, merchant: "示例服装店", paidAt: nil,
                                                       fingerprint: "screen-one", hasReceiptIdentity: false, now: recent)
        let capturedAgain = try store.saveRecognizedPayment(cents: 8750, merchant: "示例服装店", paidAt: nil,
                                                            fingerprint: "screen-two", hasReceiptIdentity: false,
                                                            now: recent.addingTimeInterval(30))
        let unrelated = try store.saveRecognizedPayment(cents: 8750, merchant: "另一家店", paidAt: nil,
                                                        fingerprint: "screen-three", hasReceiptIdentity: false, now: recent)
        guard case .saved(let capturedEntry) = captured, case .duplicate(let possibleDuplicate) = capturedAgain,
              case .saved = unrelated else { preconditionFailure("Unexpected recent payment match") }
        precondition(capturedEntry.id == possibleDuplicate.id && store.entries.count == 6)
        print("DeepSeek 响应校验、旧账本兼容、后台保存及重复账单检查通过")
    }
}
