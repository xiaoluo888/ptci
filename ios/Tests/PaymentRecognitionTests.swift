import Foundation

@main
struct PaymentRecognitionTests {
    @MainActor
    static func main() throws {
        func decode(_ contents: String, finishReason: String = "tool_calls", name: String = "extract_payment") throws -> PaymentDraft {
            let call: [String: Any] = ["type": "function", "function": ["name": name, "arguments": contents]]
            let choice: [String: Any] = ["finish_reason": finishReason, "message": ["tool_calls": [call]]]
            return try PaymentRecognition.decode(JSONSerialization.data(withJSONObject: ["choices": [choice]]))
        }

        func event(_ delta: [String: Any], finishReason: String? = nil) throws -> String {
            let choice: [String: Any] = ["delta": delta, "finish_reason": finishReason as Any? ?? NSNull()]
            let data = try JSONSerialization.data(withJSONObject: ["choices": [choice]])
            return "data: " + String(decoding: data, as: UTF8.self)
        }

        func toolDelta(_ function: [String: String], index: Int = 0) -> [String: Any] {
            ["tool_calls": [["index": index, "type": "function", "function": function]]]
        }

        func complete(_ fields: [String: Any]) throws -> String {
            let empty: [String: Any] = [
                "kind": "unknown", "amount_cents": 0, "merchant": NSNull(),
                "paid_at": NSNull(), "category": NSNull()
            ]
            let body = empty.merging(fields) { _, value in value }
            return String(decoding: try JSONSerialization.data(withJSONObject: body), as: UTF8.self)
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
            let prompt = messages[0]["content"] as! String
            precondition(prompt.contains(EntryDirection.expense.categories.joined(separator: "、")))
            precondition(prompt.contains(EntryDirection.income.categories.joined(separator: "、")))
            precondition(prompt.contains("incoming_transfer") && prompt.contains("你已收款，资金已存入零钱"))
            let tools = body["tools"] as! [[String: Any]]
            precondition(tools.count == 1 && tools[0]["type"] as? String == "function")
            let function = tools[0]["function"] as! [String: Any]
            precondition(function["strict"] as? Bool == true)
            let selection = body["tool_choice"] as! [String: Any]
            precondition((selection["function"] as? [String: String])?["name"] == function["name"] as? String)
            let schema = function["parameters"] as! [String: Any]
            let properties = schema["properties"] as! [String: [String: Any]]
            precondition(schema["additionalProperties"] as? Bool == false)
            precondition(Set(schema["required"] as! [String]) == Set(properties.keys))
            precondition((properties["kind"]?["enum"] as? [String])?.contains("incoming_transfer") == true)
            precondition(properties["amount_cents"]?["type"] as? String == "integer")
            precondition(properties["amount_cents"]?["minimum"] as? Int == 0)
            let input = messages[1]["content"] as! [[String: Any]]
            precondition(input.contains { $0["type"] as? String == "image_url" })
            precondition(body["model"] as? String == model.rawValue && body["response_format"] == nil)
            if model.provider == .bailian {
                precondition(request.url?.host == "dashscope.aliyuncs.com")
                precondition(body["enable_thinking"] as? Bool == model.requiresThinking && body["stream"] as? Bool == true)
                precondition(body["thinking"] == nil && body["temperature"] == nil)
            } else {
                precondition(request.url?.host == "api.deepseek.com" && request.url?.path == "/beta/chat/completions")
                precondition((body["thinking"] as? [String: String])?["type"] == "disabled")
                precondition(body["enable_thinking"] == nil)
            }
        }

        let response = try complete(["kind": "expense", "amount_cents": 442, "category": "餐饮"])
        let startCall = try event(toolDelta(["name": "extract_payment", "arguments": String(response.dropLast())]))
        let finishCall = try event(toolDelta(["arguments": "}"]), finishReason: "tool_calls")
        let reasoning = try event(["reasoning_content": "thinking"])
        var stream = PaymentRecognition.StreamReply()
        _ = try stream.consume(startCall)
        _ = try stream.consume(finishCall)
        precondition((try? stream.payment()) == nil)
        _ = try stream.consume("data: [DONE]")
        let streamed = try stream.payment()
        precondition(streamed.amountInCents == 442 && streamed.category == "餐饮")
        precondition((try? stream.consume(reasoning)) == nil)

        var thinkingStream = PaymentRecognition.StreamReply(allowsThinking: true)
        _ = try thinkingStream.consume(reasoning)
        _ = try thinkingStream.consume(startCall)
        _ = try thinkingStream.consume(finishCall)
        _ = try thinkingStream.consume("data: [DONE]")
        let thinkingDraft = try thinkingStream.payment()
        precondition(thinkingDraft.amountInCents == 442)

        var plainStream = PaymentRecognition.StreamReply()
        _ = try plainStream.consume(event(["content": response], finishReason: "stop"))
        _ = try plainStream.consume("data: [DONE]")
        precondition((try? plainStream.payment()) == nil)
        let secondTool = try event(toolDelta(["name": "extract_payment"], index: 1))
        precondition((try? plainStream.consume(secondTool)) == nil)

        let recognized = try decode(complete([
            "kind": "expense", "amount_cents": 442, "merchant": "示例菜场",
            "paid_at": "2026-12-10 20:37:56", "category": "餐饮"
        ]))
        precondition(recognized.kind == .expense && recognized.amountInCents == 442
                     && recognized.merchant == "示例菜场" && recognized.paidAt != nil && recognized.category == "餐饮")
        let empty = try decode(complete([:]))
        precondition(empty.kind == .unknown && empty.amountInCents == nil)
        for bad in [
            ["amount_cents": -42], ["amount_cents": 1_000_000_000], ["amount_cents": "442"],
            ["amount_cents": 442.5], ["amount_cents": true], ["amount_cents": NSNull()], ["category": 10], ["category": "餐饮美食"],
            ["category": "工资"], ["category": NSNull()], ["merchant": []], ["kind": "pending"],
            ["kind": "unknown"], ["extra": "unexpected"]
        ] as [[String: Any]] {
            let fields: [String: Any] = ["kind": "expense", "amount_cents": 442, "category": "餐饮"]
            let response = try complete(fields.merging(bad) { _, override in override })
            precondition((try? decode(response)) == nil, response)
        }
        precondition((try? decode(#"{"kind":"expense","amount_cents":442,"category":"餐饮"}"#)) == nil)
        precondition((try? decode(response, finishReason: "length")) == nil)
        precondition((try? decode(response, name: "unexpected_tool")) == nil)

        let received = try decode(complete(["kind": "income", "amount_cents": 5680, "category": "转账"]))
        for category in ["其他", "红包", NSNull()] as [Any] {
            let transfer = try decode(complete(["kind": "incoming_transfer", "amount_cents": 5680, "category": category]))
            precondition(transfer.kind.direction == .income && transfer.amountInCents == 5680 && transfer.category == "转账")
            precondition(transfer.kind.fingerprintNamespace == received.kind.fingerprintNamespace)
        }
        let incompleteTransfer = try decode(complete(["kind": "incoming_transfer"]))
        precondition(incompleteTransfer.amountInCents == nil)
        for category in ["工资", "红包"] {
            let otherIncome = try decode(complete(["kind": "income", "amount_cents": 5680, "category": category]))
            precondition(otherIncome.category == category)
        }
        let refund = try decode(complete(["kind": "refund", "amount_cents": 442, "category": "其他"]))
        precondition(refund.kind.direction == .income && refund.amountInCents == 442 && refund.category == "退款")
        let internalTransfer = try decode(complete(["kind": "internal_transfer", "amount_cents": 30000]))
        precondition(internalTransfer.kind.direction == nil && internalTransfer.amountInCents == 30000)

        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appending(path: "ledger.json")
        let legacy = #"[{"id":"00000000-0000-0000-0000-000000000001","amountInCents":123,"isIncome":false,"category":"其他","note":"","date":0}]"#
        try Data(legacy.utf8).write(to: url)

        let store = LedgerStore(fileURL: url)
        precondition(store.entries.count == 1 && !store.loadFailed)
        let first = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                    direction: .expense, category: recognized.category,
                                                    fingerprint: "receipt-one", hasReceiptIdentity: true)
        let duplicate = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                    direction: .expense, category: recognized.category,
                                                        fingerprint: "receipt-one", hasReceiptIdentity: true)
        let distinct = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                    direction: .expense, category: recognized.category,
                                                       fingerprint: "receipt-two", hasReceiptIdentity: true)
        guard case .saved(let firstEntry) = first, case .duplicate(let previousEntry) = duplicate,
              case .saved = distinct else { preconditionFailure("Unexpected save outcome") }
        precondition(firstEntry.id == previousEntry.id && firstEntry.category == "餐饮" && store.entries.count == 3)
        let forced = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                    direction: .expense, category: recognized.category,
                                                     fingerprint: "receipt-one", hasReceiptIdentity: true, allowDuplicate: true)
        guard case .saved(let newEntry) = forced else { preconditionFailure("Confirmed duplicate was skipped") }
        precondition(newEntry.id != firstEntry.id)
        let restarted = LedgerStore(fileURL: url)
        precondition(restarted.entries.count == 4 && restarted.entries.first?.date == recognized.paidAt)

        let recent = Date()
        let captured = try store.saveRecognizedPayment(cents: 8750, merchant: "示例服装店", paidAt: nil, direction: .expense, category: "购物",
                                                       fingerprint: "screen-one", hasReceiptIdentity: false, now: recent)
        let capturedAgain = try store.saveRecognizedPayment(cents: 8750, merchant: "示例服装店", paidAt: nil, direction: .expense, category: "购物",
                                                            fingerprint: "screen-two", hasReceiptIdentity: false,
                                                            now: recent.addingTimeInterval(30))
        let unrelated = try store.saveRecognizedPayment(cents: 8750, merchant: "另一家店", paidAt: nil, direction: .expense, category: "购物",
                                                        fingerprint: "screen-three", hasReceiptIdentity: false, now: recent)
        guard case .saved(let capturedEntry) = captured, case .duplicate(let possibleDuplicate) = capturedAgain,
              case .saved = unrelated else { preconditionFailure("Unexpected recent payment match") }
        precondition(capturedEntry.id == possibleDuplicate.id && store.entries.count == 6)
        let refundSaved = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                          direction: .income, category: refund.category,
                                                          fingerprint: "receipt-one", hasReceiptIdentity: true)
        let refundAgain = try store.saveRecognizedPayment(cents: 442, merchant: recognized.merchant, paidAt: recognized.paidAt,
                                                          direction: .income, category: refund.category,
                                                          fingerprint: "receipt-one", hasReceiptIdentity: true)
        guard case .saved(let refundEntry) = refundSaved, case .duplicate(let previousRefund) = refundAgain else {
            preconditionFailure("A refund must be distinct from its original payment")
        }
        precondition(refundEntry.isIncome && refundEntry.category == "退款" && refundEntry.id == previousRefund.id)
        let pairedTotals = LedgerTotals([firstEntry, refundEntry])
        precondition(pairedTotals.income == 442 && pairedTotals.expense == 442 && pairedTotals.balance == 0)

        let legacyHome = LedgerEntry(amountInCents: 100, direction: .expense, category: "住房", note: "", date: recent)
        let newHome = LedgerEntry(amountInCents: 200, direction: .expense, category: "居住", note: "", date: recent)
        let grouped = LedgerTotals.byCategory([legacyHome, newHome], direction: .expense)
        precondition(legacyHome.displayCategory == "居住" && legacyHome.matches("住房"))
        precondition(grouped.count == 1 && grouped.first?.category == "居住" && grouped.first?.cents == 300)
        print("交易方向、分类、模型请求、退款去重和账本兼容检查通过")
    }
}
