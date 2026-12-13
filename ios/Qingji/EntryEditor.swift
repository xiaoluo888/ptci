import SwiftUI

struct EntryEditor: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var ledger: LedgerStore
    @State private var direction: EntryDirection
    @State private var amount: String
    @State private var category: String
    @State private var note: String
    @State private var date: Date
    @State private var operationFailed = false
    @State private var confirmingDelete = false
    @State private var duplicateOf: LedgerEntry?
    @State private var duplicateSaved = false
    @State private var closeAfterDuplicate = false
    @FocusState private var focusingAmount: Bool

    let entry: LedgerEntry?
    let onSave: (Date) -> Void

    private let paymentDraft: PaymentDraft?

    init(entry: LedgerEntry?, date: Date, paymentDraft: PaymentDraft? = nil, onSave: @escaping (Date) -> Void) {
        self.entry = entry
        self.onSave = onSave
        self.paymentDraft = paymentDraft
        let direction = entry?.direction ?? paymentDraft?.kind.direction ?? .expense
        let cents = entry?.amountInCents ?? paymentDraft?.amountInCents
        _direction = State(initialValue: direction)
        _amount = State(initialValue: cents.map(Money.editableAmount) ?? "")
        _category = State(initialValue: entry?.displayCategory ?? paymentDraft?.category ?? direction.categories[0])
        _note = State(initialValue: entry?.note ?? paymentDraft?.merchant ?? "")
        _date = State(initialValue: entry?.date ?? paymentDraft?.paidAt ?? date)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("收支", selection: $direction) {
                        ForEach(EntryDirection.allCases) { value in
                            Text(value.rawValue).tag(value)
                        }
                    }
                    .pickerStyle(.segmented)

                    TextField("金额（元）", text: $amount)
                        #if os(iOS)
                        .keyboardType(.decimalPad)
                        #endif
                        .font(.system(.largeTitle, design: .rounded, weight: .semibold))
                        .monospacedDigit()
                        .focused($focusingAmount)
                        .accessibilityLabel("金额（元）")
                    if let paymentDraft {
                        Text(paymentDraft.amountInCents == nil
                            ? "没认出交易金额，请手动填写。"
                            : "请核对金额和分类后保存。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Section {
                    Picker("分类", selection: $category) {
                        ForEach(direction.categories, id: \.self) { value in
                            Label(value, systemImage: direction.icon(for: value)).tag(value)
                        }
                    }
                    DatePicker("日期", selection: $date, displayedComponents: [.date, .hourAndMinute])
                    TextField("备注", text: $note)
                }
                if entry != nil {
                    Section {
                        Button("删除这笔", role: .destructive) { confirmingDelete = true }
                    }
                }
            }
            .navigationTitle(entry == nil ? "记一笔" : "编辑记录")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存", action: save)
                        .disabled(Money.parse(amount) == nil)
                }
            }
            .onChange(of: direction) { _, value in
                category = value.categories[0]
            }
            .onAppear { focusingAmount = entry == nil && paymentDraft?.amountInCents == nil }
            .alert("账本暂时无法写入", isPresented: $operationFailed) {
                Button("好", role: .cancel) {}
            } message: {
                Text("请再试一次。")
            }
            .confirmationDialog("删除这笔记录？", isPresented: $confirmingDelete, titleVisibility: .visible) {
                Button("删除", role: .destructive, action: delete)
                Button("取消", role: .cancel) {}
            }
            .sheet(item: $duplicateOf, onDismiss: finishDuplicate) { previous in
                DuplicatePrompt(previous: previous, skip: skipDuplicate, record: recordDuplicate)
                    .presentationDetents([.height(320)])
                    .presentationDragIndicator(.visible)
                    .interactiveDismissDisabled()
            }
        }
    }

    private func save() {
        guard let cents = Money.parse(amount) else { return }
        if let paymentDraft {
            do {
                let result = try ledger.saveRecognized(recognized(cents: cents, draft: paymentDraft), date: date)
                if case .duplicate(let previous) = result {
                    duplicateOf = previous
                    return
                }
                onSave(date)
                dismiss()
            } catch {
                operationFailed = true
            }
            return
        }
        let saved = LedgerEntry(
            id: entry?.id ?? UUID(),
            amountInCents: cents,
            direction: direction,
            category: category,
            note: note.trimmingCharacters(in: .whitespacesAndNewlines),
            date: date,
            paymentFingerprint: entry?.paymentFingerprint
        )
        do {
            try ledger.save(saved)
            onSave(date)
            dismiss()
        } catch {
            operationFailed = true
        }
    }

    /// 查重身份用截图上的交易时间，不用记录时刻：同一笔被识别两次，身份才会一样。
    /// 入账日期另由 `date` 传入——用户可能在核对页把日期改掉，改了就按改后的记。
    private func recognized(cents: Int64, draft: PaymentDraft) -> RecognizedPayment {
        RecognizedPayment(
            cents: cents,
            direction: direction,
            category: category,
            merchant: note.trimmingCharacters(in: .whitespacesAndNewlines),
            paidAt: draft.paidAt
        )
    }

    private func skipDuplicate() {
        duplicateSaved = false
        closeAfterDuplicate = true
        duplicateOf = nil
    }

    private func recordDuplicate() {
        guard let cents = Money.parse(amount), let paymentDraft else { return }
        do {
            _ = try ledger.saveRecognized(recognized(cents: cents, draft: paymentDraft), date: date, allowDuplicate: true)
            duplicateSaved = true
            closeAfterDuplicate = true
            duplicateOf = nil
        } catch {
            // 写不进去就关掉提示卡，留在编辑器里让用户重试。
            closeAfterDuplicate = false
            duplicateOf = nil
            operationFailed = true
        }
    }

    private func finishDuplicate() {
        guard closeAfterDuplicate else { return }
        closeAfterDuplicate = false
        if duplicateSaved {
            duplicateSaved = false
            onSave(date)
        }
        dismiss()
    }

    private func delete() {
        guard let entry else { return }
        do {
            try ledger.remove(entry.id)
            dismiss()
        } catch {
            operationFailed = true
        }
    }
}

/// 撞上重复：不许直接插库，也不许直接丢掉。用户不表态按不记录处理。
private struct DuplicatePrompt: View {
    let previous: LedgerEntry
    let skip: () -> Void
    let record: () -> Void

    @State private var remaining = 6

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Label("这笔可能已经记过", systemImage: "doc.on.doc.fill")
                .font(.headline)
                .foregroundStyle(Color.orange)

            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline) {
                    Text(previous.note.isEmpty ? previous.displayCategory : previous.note)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(2)
                    Spacer(minLength: 12)
                    Text(Money.format(previous.amountInCents))
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                }
                Text("\(previous.direction.rawValue) · \(previous.displayCategory) · "
                     + previous.date.formatted(.dateTime.month().day().hour().minute()))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 12))

            Text("不表态就按不记录处理，还有 \(remaining) 秒。")
                .font(.footnote)
                .foregroundStyle(.secondary)

            HStack(spacing: 12) {
                Button("跳过", action: skip)
                    .buttonStyle(.bordered)
                Button("仍然记一笔", action: record)
                    .buttonStyle(.borderedProminent)
                    .tint(LedgerColors.action)
            }
            .frame(maxWidth: .infinity)
        }
        .padding(20)
        .task {
            while remaining > 0 {
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
                remaining -= 1
            }
            skip()
        }
    }
}
