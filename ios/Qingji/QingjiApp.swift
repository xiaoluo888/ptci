import SwiftUI

@main
struct QingjiApp: App {
    @StateObject private var ledger = LedgerStore.shared

    var body: some Scene {
        WindowGroup {
            LedgerView()
                .environmentObject(ledger)
                .tint(.teal)
        }
    }
}
