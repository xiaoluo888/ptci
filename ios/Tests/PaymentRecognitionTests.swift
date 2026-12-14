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
                "kind": "unknown", "amount_cents": 0, "deduct_cents": 0, "merchant": NSNull(),
                "paid_at": NSNull(), "category": NSNull()
            ]
            let body = empty.merging(fields) { _, value in value }
            return String(decoding: try JSONSerialization.data(withJSONObject: body), as: UTF8.self)
        }

        precondition(PaymentModel.bailianModels.map(\.rawValue) == [
            "qwen4-max", "glm-5.4", "kimi-k3.1-pro", "deepseek-v4.1-flash-1017", "deepseek-v4.1-flash", "qwen4-35b-a3b"
        ])
        // 中转站转发同一个 1017，标识和请求体里的 model 分开，别撞到百炼那条。
        precondition(PaymentModel.allCases.count == 8)
        precondition(PaymentModel.relayDeepSeek1017.modelID == "deepseek-v4.1-flash")
        precondition(PaymentModel.relayDeepSeek1017.rawValue != PaymentModel.deepSeekV41Flash.rawValue)
        precondition(PaymentModel(rawValue: PaymentModel.relayDeepSeek1017.rawValue) == .relayDeepSeek1017)
        precondition(PaymentModel.relayDeepSeek1017.provider == .relay
                     && PaymentModel.relayDeepSeek1017.provider.title == "中转站")
        precondition(PaymentModel.relayDeepSeek1017.streaming && !PaymentModel.deepSeekFlash.streaming)
        let deepSeekKeychain = PaymentAPIKey.item(for: .deepSeek)
        let bailianKeychain = PaymentAPIKey.item(for: .bailian)
        let relayKeychain = PaymentAPIKey.item(for: .relay)
        precondition(deepSeekKeychain.values.contains { ($0 as? String) == "com.qingji.app.ios.deepseek" })
        precondition(bailianKeychain.values.contains { ($0 as? String) == "com.qingji.app.ios.bailian" })
        precondition(relayKeychain.values.contains { ($0 as? String) == "com.qingji.app.ios.relay" })

        for model in PaymentModel.allCases {
            let request = try PaymentRecognition.makeRequest(model: model, image: Data([0x01]), key: "sk-test")
            let body = try JSONSerialization.jsonObject(with: request.httpBody!) as! [String: Any]
            let messages = body["messages"] as! [[String: Any]]
            let prompt = messages[0]["content"] as! String
            precondition(prompt.contains(EntryDirection.expense.categories.joined(separator: "、")))
            precondition(prompt.contains(EntryDirection.income.categories.joined(separator: "、")))
            precondition(prompt.contains("incoming_transfer") && prompt.contains("你已收款，资金已存入零钱"))
            // 转出别被「收款方」「转账」骗成收入
            precondition(prompt.contains("「收款方」「收款人」「转账给」「已转账」"))
            precondition(prompt.contains("只看到「转账」「收款」「转账金额」不能算"))
            // 退款、支出都要扣掉红包和优惠，但不能重复扣减
            precondition(prompt.contains("deduct_cents") && prompt.contains("退款金额 ¥7.50"))
            precondition(prompt.contains("账本只记实际退回的 7.30 元"))
            precondition(prompt.contains("实付款 ¥7.30") && prompt.contains("不要重复扣减"))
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
            precondition(properties["deduct_cents"]?["type"] as? String == "integer")
            precondition(properties["deduct_cents"]?["minimum"] as? Int == 0)
            let input = messages[1]["content"] as! [[String: Any]]
            precondition(input.contains { $0["type"] as? String == "image_url" })
            precondition(body["model"] as? String == model.modelID && body["response_format"] == nil)
            switch model.provider {
            case .bailian:
                precondition(request.url?.host == "dashscope.aliyuncs.com")
                precondition(body["enable_thinking"] as? Bool == model.requiresThinking && body["stream"] as? Bool == true)
                precondition(body["thinking"] == nil && body["temperature"] == nil)
            case .deepSeek:
                precondition(request.url?.host == "api.deepseek.com" && request.url?.path == "/beta/chat/completions")
                precondition((body["thinking"] as? [String: String])?["type"] == "disabled")
                precondition(body["enable_thinking"] == nil && body["stream"] == nil)
            case .relay:
                precondition(request.url?.host == "www.codeok.cc" && request.url?.path == "/v1/chat/completions")
                precondition(body["model"] as? String == "deepseek-v4.1-flash")
                precondition(body["stream"] as? Bool == true)
                precondition(body["temperature"] as? Int == 0)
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
            ["kind": "unknown"], ["extra": "unexpected"],
            ["deduct_cents": -1], ["deduct_cents": 443], ["deduct_cents": "20"], ["deduct_cents": 442.5],
            ["deduct_cents": NSNull()]
        ] as [[String: Any]] {
            let fields: [String: Any] = ["kind": "expense", "amount_cents": 442, "category": "餐饮"]
            let response = try complete(fields.merging(bad) { _, override in override })
            precondition((try? decode(response)) == nil, response)
        }

        // 淘宝退款：一共 7.50 元里有 0.20 元红包，实际只退 7.30 元。
        let redPacketRefund = try decode(complete([
            "kind": "refund", "amount_cents": 750, "deduct_cents": 20, "merchant": "示例淘宝店", "category": "其他"
        ]))
        precondition(redPacketRefund.kind == .refund && redPacketRefund.amountInCents == 730
                     && redPacketRefund.category == "退款")
        let discountedExpense = try decode(complete([
            "kind": "expense", "amount_cents": 750, "deduct_cents": 20, "category": "购物"
        ]))
        precondition(discountedExpense.amountInCents == 730 && discountedExpense.kind == .expense)
        let allDeducted = try decode(complete([
            "kind": "expense", "amount_cents": 750, "deduct_cents": 750, "category": "购物"
        ]))
        precondition(allDeducted.amountInCents == nil)
        precondition((try? decode(#"{"kind":"expense","amount_cents":442,"category":"餐饮"}"#)) == nil)
        precondition((try? decode(response, finishReason: "length")) == nil)
        precondition((try? decode(response, name: "unexpected_tool")) == nil)

        let received = try decode(complete(["kind": "income", "amount_cents": 5680, "category": "转账"]))
        for category in ["其他", "红包", NSNull()] as [Any] {
            let transfer = try decode(complete(["kind": "incoming_transfer", "amount_cents": 5680, "category": category]))
            precondition(transfer.kind.direction == .income && transfer.amountInCents == 5680 && transfer.category == "转账")
            precondition(transfer.kind.direction == received.kind.direction)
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
        let payment = RecognizedPayment(cents: 442, direction: .expense, category: recognized.category,
                                        merchant: recognized.merchant, paidAt: recognized.paidAt)
        let first = try store.saveRecognized(payment)
        let duplicate = try store.saveRecognized(payment)
        // 换一张截图、换一个模型，只要方向、金额、商户、交易时间一样，就是同一笔。
        let samePaymentOtherScreenshot = try store.saveRecognized(payment)
        let anotherMerchant = try store.saveRecognized(RecognizedPayment(
            cents: 442, direction: .expense, category: recognized.category,
            merchant: "另一家菜场", paidAt: recognized.paidAt
        ))
        guard case .saved(let firstEntry) = first, case .duplicate(let previousEntry) = duplicate,
              case .duplicate = samePaymentOtherScreenshot, case .saved = anotherMerchant else {
            preconditionFailure("Unexpected save outcome")
        }
        precondition(firstEntry.id == previousEntry.id && firstEntry.category == "餐饮" && store.entries.count == 3)
        let forced = try store.saveRecognized(payment, allowDuplicate: true)
        guard case .saved(let newEntry) = forced else { preconditionFailure("Confirmed duplicate was skipped") }
        precondition(newEntry.id != firstEntry.id)
        let restarted = LedgerStore(fileURL: url)
        precondition(restarted.entries.count == 4 && restarted.entries.first?.date == recognized.paidAt)

        // 相册那张截图没有交易时间，只能退化成 30 分钟窗口。
        let recent = Date()
        let captured = try store.saveRecognized(RecognizedPayment(
            cents: 8750, direction: .expense, category: "购物", merchant: "示例服装店", paidAt: nil
        ), now: recent)
        let capturedAgain = try store.saveRecognized(RecognizedPayment(
            cents: 8750, direction: .expense, category: "购物", merchant: "示例服装店", paidAt: nil
        ), now: recent.addingTimeInterval(30))
        let beyondWindow = try store.saveRecognized(RecognizedPayment(
            cents: 8750, direction: .expense, category: "购物", merchant: "示例服装店", paidAt: nil
        ), now: recent.addingTimeInterval(31 * 60))
        let unrelated = try store.saveRecognized(RecognizedPayment(
            cents: 8750, direction: .expense, category: "购物", merchant: "另一家店", paidAt: nil
        ), now: recent)
        guard case .saved(let capturedEntry) = captured, case .duplicate(let possibleDuplicate) = capturedAgain,
              case .saved = beyondWindow, case .saved = unrelated else {
            preconditionFailure("Unexpected recent payment match")
        }
        precondition(capturedEntry.id == possibleDuplicate.id && store.entries.count == 7)

        // 快捷指令先按截图上的时间记下，再从相册识别同一笔：没有交易时间也要认出来。
        let receiptPayment = RecognizedPayment(cents: 3300, direction: .expense, category: "餐饮",
                                               merchant: "示例咖啡店", paidAt: recent)
        guard case .saved = try store.saveRecognized(receiptPayment) else {
            preconditionFailure("First receipt save failed")
        }
        let albumCopy = try store.saveRecognized(RecognizedPayment(
            cents: 3300, direction: .expense, category: "餐饮", merchant: "示例咖啡店", paidAt: nil
        ), now: recent.addingTimeInterval(120))
        guard case .duplicate = albumCopy else { preconditionFailure("同一笔走另一条路没被认出来") }

        let refundSaved = try store.saveRecognized(RecognizedPayment(
            cents: 442, direction: .income, category: refund.category,
            merchant: recognized.merchant, paidAt: recognized.paidAt
        ))
        let refundAgain = try store.saveRecognized(RecognizedPayment(
            cents: 442, direction: .income, category: refund.category,
            merchant: recognized.merchant, paidAt: recognized.paidAt
        ))
        guard case .saved(let refundEntry) = refundSaved, case .duplicate(let previousRefund) = refundAgain else {
            preconditionFailure("A refund must be distinct from its original payment")
        }
        precondition(refundEntry.isIncome && refundEntry.category == "退款" && refundEntry.id == previousRefund.id)
        let pairedTotals = LedgerTotals([firstEntry, refundEntry])
        precondition(pairedTotals.income == 442 && pairedTotals.expense == 442 && pairedTotals.balance == 0)

        // 商户归一：全角括号、空格、大小写不同也要算同一家。
        precondition(PaymentIdentity.normalize("麦当劳（万象城店）") == PaymentIdentity.normalize(" 麦当劳 万象城店"))
        precondition(PaymentIdentity.normalize("Starbucks 星巴克") == PaymentIdentity.normalize("starbucks星巴克"))
        precondition(PaymentIdentity.timeKey(for: recognized.paidAt!) == "202612102037")
        // 不同模型给出的秒数会有抖动，同一分钟内必须算同一个身份。
        precondition(PaymentIdentity.timeKey(for: recognized.paidAt!.addingTimeInterval(-20))
                     == PaymentIdentity.timeKey(for: recognized.paidAt!))

        // 后台快捷指令写完盘，前台重读就能看到并打开「查看这笔」。
        let backgroundWriter = LedgerStore(fileURL: url)
        let backgroundSave = try backgroundWriter.saveRecognized(RecognizedPayment(
            cents: 6600, direction: .expense, category: "餐饮", merchant: "后台写入", paidAt: recent
        ))
        guard case .saved(let backgroundEntry) = backgroundSave else {
            preconditionFailure("Background save failed")
        }
        precondition(!store.entries.contains { $0.id == backgroundEntry.id })
        store.reloadFromDisk()
        precondition(store.entries.contains { $0.id == backgroundEntry.id })
        precondition(LedgerStore(fileURL: url).entries.count == store.entries.count)

        // 核对页把日期改到三天后：入账按改后的日期，查重仍按截图上的交易时间。
        let editPayment = RecognizedPayment(cents: 2199, direction: .expense, category: "餐饮",
                                            merchant: "改期测试店", paidAt: recognized.paidAt)
        let shiftedDate = recognized.paidAt!.addingTimeInterval(3 * 86_400)
        guard case .saved(let shiftedEntry) = try store.saveRecognized(editPayment, date: shiftedDate) else {
            preconditionFailure("改了日期反而没存进去")
        }
        precondition(shiftedEntry.date == shiftedDate, "入账日期没跟着用户的改动走")
        guard case .duplicate(let stillSame) = try store.saveRecognized(
            editPayment, date: shiftedDate.addingTimeInterval(86_400)
        ) else {
            preconditionFailure("改了入账日期就把同一笔认成新的了")
        }
        precondition(stillSame.id == shiftedEntry.id)

        // 前台进程拿着旧快照写盘，不能抹掉快捷指令（另一个进程）刚记的那笔。
        let raceURL = directory.appending(path: "race.json")
        let foreground = LedgerStore(fileURL: raceURL)
        let shortcut = LedgerStore(fileURL: raceURL)
        guard case .saved = try foreground.saveRecognized(RecognizedPayment(
            cents: 100, direction: .expense, category: "其他", merchant: "前台店", paidAt: recognized.paidAt
        )) else { preconditionFailure("前台第一笔写入失败") }
        guard case .saved(let shortcutEntry) = try shortcut.saveRecognized(RecognizedPayment(
            cents: 200, direction: .expense, category: "其他", merchant: "后台店",
            paidAt: recognized.paidAt!.addingTimeInterval(60)
        )) else { preconditionFailure("快捷指令写入失败") }
        // 前台完全不知道后台写过，直接记自己的第二笔。
        try foreground.save(LedgerEntry(amountInCents: 300, direction: .expense, category: "其他",
                                        note: "前台第二笔", date: recent))
        let afterRace = LedgerStore(fileURL: raceURL)
        precondition(afterRace.entries.contains { $0.id == shortcutEntry.id }, "后台记录被前台覆盖了")
        precondition(afterRace.entries.count == 3)

        // 一条记录坏掉只丢那一条，剩下的账还得能打开、能继续记。
        let mixedURL = directory.appending(path: "mixed.json")
        try Data("""
        [{"id":"\(UUID().uuidString)","amountInCents":100,"isIncome":false,"category":"餐饮","note":"好的","date":0},
         {"id":"broken","amountInCents":200}]
        """.utf8).write(to: mixedURL)
        let mixed = LedgerStore(fileURL: mixedURL)
        precondition(!mixed.loadFailed && mixed.entries.count == 1 && mixed.entries.first?.note == "好的")
        try mixed.save(LedgerEntry(amountInCents: 500, direction: .expense, category: "其他",
                                   note: "新记账", date: recent))
        precondition(LedgerStore(fileURL: mixedURL).entries.count == 2)

        // 整份读不出来：原文件备份留底，从空账本继续，不能把用户锁死。
        let corruptURL = directory.appending(path: "corrupt.json")
        try Data("这根本不是账本".utf8).write(to: corruptURL)
        let corrupt = LedgerStore(fileURL: corruptURL)
        precondition(!corrupt.loadFailed && corrupt.entries.isEmpty)
        precondition(corrupt.recoveredBackup.map { FileManager.default.fileExists(atPath: $0.path) } == true)
        try corrupt.save(LedgerEntry(amountInCents: 900, direction: .income, category: "红包",
                                     note: "恢复后", date: recent))
        precondition(LedgerStore(fileURL: corruptURL).entries.count == 1)

        let legacyHome = LedgerEntry(amountInCents: 100, direction: .expense, category: "住房", note: "", date: recent)
        let newHome = LedgerEntry(amountInCents: 200, direction: .expense, category: "居住", note: "", date: recent)
        let grouped = LedgerTotals.byCategory([legacyHome, newHome], direction: .expense)
        precondition(legacyHome.displayCategory == "居住" && legacyHome.matches("住房"))
        precondition(grouped.count == 1 && grouped.first?.category == "居住" && grouped.first?.cents == 300)
        checkLedgerPeriods()
        checkExpenseShares()
        print("交易方向、分类、红包抵扣、跨路径查重、账本重读和日周月统计、分类占比检查通过")
    }

    private static func checkLedgerPeriods() {
        func date(_ year: Int, _ month: Int, _ day: Int) -> Date {
            LedgerDates.calendar.date(from: DateComponents(year: year, month: month, day: day))!
        }
        func entry(_ date: Date, _ cents: Int64, income: Bool = false) -> LedgerEntry {
            LedgerEntry(amountInCents: cents, direction: income ? .income : .expense,
                        category: income ? "退款" : "餐饮", note: "", date: date)
        }

        // 2027 年元旦是周五，本周的周一在上一年。
        let friday = date(2027, 1, 1)
        let monday = date(2026, 12, 28)
        let nextMonday = date(2027, 1, 4)
        let rows = [
            entry(date(2027, 2, 1), 8000),
            entry(nextMonday, 400),
            entry(nextMonday.addingTimeInterval(-1), 300),
            entry(date(2027, 1, 2), 200),
            entry(friday, 99, income: true),
            entry(friday, 101),
            entry(monday, 500),
            entry(monday.addingTimeInterval(-1), 999)
        ]
        let day = LedgerOverview(rows, date: friday, selected: .today)
        let week = LedgerOverview(rows, date: friday, selected: .week)
        let month = LedgerOverview(rows, date: friday, selected: .month)
        precondition(day.totals.expense == 101 && day.totals.balance == -2)
        precondition(week.totals.expense == 1101 && week.totals.expenseCount == 4)
        precondition(month.totals.expense == 1001 && month.totals.income == 99)
        precondition(week.entries.map(\.id) == rows[2...6].map(\.id))
        for result in [day, week, month] {
            precondition(result.breakdown.total == result.totals.expense)
            precondition(result.breakdown.slices.map(\.percent) == [100])
        }
        let newWeek = LedgerOverview(rows, date: nextMonday, selected: .week)
        precondition(newWeek.totals.expense == 400 && newWeek.entries.count == 1)
        let leapDay = date(2024, 2, 29)
        precondition(LedgerPeriod.month.range(containing: leapDay) == date(2024, 2, 1)..<date(2024, 3, 1))
        // 在有夏令时的时区，自然日不一定是 24 小时。
        let spring = date(2026, 3, 8)
        precondition(LedgerPeriod.today.range(containing: spring).upperBound == date(2026, 3, 9))
    }

    private static func checkExpenseShares() {
        func expense(_ category: String, _ value: Int64) -> LedgerEntry {
            LedgerEntry(amountInCents: value, direction: .expense, category: category, note: "", date: Date())
        }
        let refund = LedgerEntry(amountInCents: 1000, direction: .income, category: "退款", note: "", date: Date())
        precondition(ExpenseShares([]).slices.isEmpty && ExpenseShares([refund]).slices.isEmpty)
        let rows = [expense("医疗", 1500), expense("购物", 79108), expense("其他", 146500),
                    expense("餐饮", 22300), expense("购物", 7892), expense("通讯", 8927), refund]
        let chart = ExpenseShares(rows)
        precondition(chart.total == 266227 && Money.compact(chart.total) == "2,662.27")
        precondition(chart.slices.map(\.category) == ["其他", "购物", "餐饮", "通讯", "医疗"])
        precondition(chart.slices.map(\.percent) == [55, 32, 8, 3, 0])
        precondition(abs(chart.slices.reduce(0) { $0 + $1.fraction } - 1) < 0.000001)
        let six = ExpenseShares(rows + [expense("交通", 1000)])
        precondition(six.total == 267227 && six.slices.count == 5)
        precondition(six.slices[0].percent == 54 && six.slices[4].category == "医疗")
        precondition(Money.compact(1490) == "14.90" && Money.compact(1234567) == "1.2万")
    }
}
