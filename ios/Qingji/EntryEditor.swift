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
        }
    }

    private func save() {
        guard let cents = Money.parse(amount) else { return }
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
