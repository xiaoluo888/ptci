import SwiftUI

struct PaymentModelSettings: View {
    @Environment(\.dismiss) private var dismiss
    @State private var provider: PaymentModel.Provider
    @State private var bailianModel: PaymentModel
    @State private var apiKey = ""
    @State private var saveError: String?
    @State private var allowsThinking: Bool

    init() {
        let model = PaymentModel.selected
        _provider = State(initialValue: model.provider)
        _bailianModel = State(initialValue: model.provider == .bailian ? model : .qwen4Max)
        _allowsThinking = State(initialValue: model.requiresThinking)
    }

    private var model: PaymentModel {
        switch provider {
        case .deepSeek: .deepSeekFlash
        case .bailian: bailianModel
        case .relay: .relayDeepSeek1017
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("识别服务") {
                    Picker("服务商", selection: $provider) {
                        ForEach(PaymentModel.Provider.allCases, id: \.self) { value in
                            Text(value.title).tag(value)
                        }
                    }
                    if provider == .bailian {
                        Picker("模型", selection: $bailianModel) {
                            ForEach(PaymentModel.bailianModels, id: \.self) { value in
                                Text(value.rawValue).tag(value)
                            }
                        }
                    } else {
                        LabeledContent("模型", value: model.modelID)
                    }
                }

                Section {
                    SecureField((try? PaymentAPIKey.read(for: provider)) == nil
                                ? "输入 API Key" : "已保存，输入可替换", text: $apiKey)
                    #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    #endif
                } header: {
                    Text("\(provider.title) API Key")
                } footer: {
                    Text("Key 保存在这台设备的钥匙串。")
                }

                Section {
                    if model.requiresThinking {
                        Toggle("为 glm-5.4 开启思考", isOn: $allowsThinking)
                    } else {
                        LabeledContent("思考模式", value: "关闭")
                    }
                } footer: {
                    Text(model.requiresThinking
                         ? "百炼的 glm-5.4 只支持思考模式，开启后才能用它识别账单。支付截图会发送给百炼。"
                         : "支付截图会发送给\(provider.title)。")
                }
            }
            .navigationTitle("识别模型")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存", action: save)
                        .disabled(model.requiresThinking && !allowsThinking)
                }
            }
            .onChange(of: provider) { _, _ in
                apiKey = ""
                allowsThinking = false
            }
            .onChange(of: bailianModel) { _, _ in allowsThinking = false }
            .alert("无法保存设置", isPresented: Binding(
                get: { saveError != nil },
                set: { if !$0 { saveError = nil } }
            )) {
                Button("好", role: .cancel) { saveError = nil }
            } message: {
                Text(saveError ?? "")
            }
        }
    }

    private func save() {
        do {
            if !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                try PaymentAPIKey.save(apiKey, for: provider)
            }
            model.select()
            dismiss()
        } catch {
            saveError = error.localizedDescription
        }
    }
}
