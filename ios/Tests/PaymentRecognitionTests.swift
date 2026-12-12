import Foundation

@main
struct PaymentRecognitionTests {
    @MainActor
    static func main() throws {
        func decode(_ contents: String, finishReason: String = "stop") throws -> PaymentDraft {
            let response = ["choices": [["finish_reason": finishReason, "message": ["content": contents]]]]
            return try PaymentRecognition.decode(JSONSerialization.data(withJSONObject: response))
        }

        precondition(PaymentModel.bailianModels.map(\.rawValue) == [
            "qwen4-max", "glm-5.4", "kimi-k3.1-pro", "deepseek-v4.1-flash-1017", "deepseek-v4.1-flash", "qwen4-35b-a3b"
        ])
        let deepSeekKeychain = PaymentAPIKey.item(for: .deepSeek)
        let bailianKeychain = PaymentAPIKey.item(for: .bailian)
        precondition(deepSeekKeychain.values.contains { ($0 as? String) == "com.qingji.app.ios.deepseek" })
        precondition(bailianKeychain.values.contains { ($0 as? String) == "com.qingji.app.ios.bailian" })

        for model in PaymentModel.allCases {
            let request = try PaymentRecognition.makeRequest(model: model, image: Data([0x01]), key: "sk-test")
            let body = try JSONSerialization.jsonObject(with: request.httpBody!) as! [String: Any]
            let messages = body["messages"] as! [[String: Any]]
            let input = messages[1]["content"] as! [[String: Any]]
            precondition(input.contains { $0["type"] as? String == "image_url" })
            precondition(body["model"] as? String == model.rawValue)
            if model.provider == .bailian {
                precondition(request.url?.host == "dashscope.aliyuncs.com")
                precondition(body["enable_thinking"] as? Bool == model.requiresThinking && body["stream"] as? Bool == true)
                precondition(body["thinking"] == nil && body["temperature"] == nil)
            } else {
                precondition(request.url?.host == "api.deepseek.com")
                precondition((body["thinking"] as? [String: String])?["type"] == "disabled")
                precondition(body["enable_thinking"] == nil)
            }
        }

        var stream = PaymentRecognition.StreamReply()
        _ = try stream.consume(#"data: {"choices":[{"delta":{"content":"{\"amount_cents\":442"}}]}"#)
        _ = try stream.consume(#"data: {"choices":[{"delta":{"content":"}"},"finish_reason":"stop"}]}"#)
        precondition((try? stream.payment()) == nil)
        _ = try stream.consume("data: [DONE]")
        let streamed = try stream.payment()
        precondition(streamed.amountInCents == 442)
        precondition((try? stream.consume(#"data: {"choices":[{"delta":{"reasoning_content":"thinking"}}]}"#)) == nil)
        var thinkingStream = PaymentRecognition.StreamReply(allowsThinking: true)
        _ = try thinkingStream.consume(#"data: {"choices":[{"delta":{"reasoning_content":"thinking"}}]}"#)
        _ = try thinkingStream.consume(#"data: {"choices":[{"delta":{"content":"{\"amount_cents\":442}"},"finish_reason":"stop"}]}"#)
        _ = try thinkingStream.consume("data: [DONE]")
        let thinkingDraft = try thinkingStream.payment()
        precondition(thinkingDraft.amountInCents == 442)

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
        print("服务商配置、模型请求、响应校验及后台账本写入检查通过")
    }
}
