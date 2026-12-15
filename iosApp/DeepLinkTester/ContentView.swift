import SwiftUI
import Core

struct ContentView: View {
    @EnvironmentObject private var appModel: CompanionAppModel
    @EnvironmentObject private var storeKitManager: StoreKitManager

    var body: some View {
        TabView(selection: $appModel.selectedTab) {
            LinkTesterView()
                .tabItem {
                    Label("Tester", systemImage: "link")
                }
                .tag(0)

            AasaDiagnosticsView()
                .tabItem {
                    Label("Diagnostics", systemImage: "checkmark.shield")
                }
                .tag(1)

            AccountAndProView()
                .tabItem {
                    Label("Pro & Sync", systemImage: "crown")
                }
                .tag(2)
        }
        .task {
            await storeKitManager.loadProducts()
            await storeKitManager.refreshEntitlements()
        }
    }
}

struct AccountAndProView: View {
    @EnvironmentObject private var storeKitManager: StoreKitManager
    @EnvironmentObject private var appModel: CompanionAppModel

    var body: some View {
        NavigationStack {
            List {
                Section("Cross-Platform Entitlement") {
                    HStack {
                        Text("Active Tier")
                        Spacer()
                        Text(storeKitManager.activeTierLabel)
                            .fontWeight(.semibold)
                            .foregroundStyle(storeKitManager.isProOrTeam ? .green : .secondary)
                    }

                    if let statusMessage = storeKitManager.statusMessage {
                        Text(statusMessage)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Section("StoreKit 2 Plans") {
                    if storeKitManager.products.isEmpty {
                        Text("No StoreKit products loaded yet. Configure StoreKit Products in Xcode to test locally.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(storeKitManager.products, id: \.id) { product in
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(product.displayName)
                                        .font(.headline)
                                    Text(product.description)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button(product.displayPrice) {
                                    Task {
                                        await storeKitManager.purchase(product)
                                    }
                                }
                                .buttonStyle(.borderedProminent)
                                .disabled(storeKitManager.isPurchasing)
                            }
                            .padding(.vertical, 4)
                        }
                    }

                    Button("Restore Purchases") {
                        Task {
                            await storeKitManager.restorePurchases()
                        }
                    }
                }

                Section("Firebase Cloud Sync & Teams") {
                    if let workspace = appModel.activeWorkspaceId {
                        LabeledContent("Active Workspace", value: workspace)
                    }
                    if let collection = appModel.activeCollectionId {
                        LabeledContent("Shared Collection", value: collection)
                    }
                    Text("Collections, environments, and Apple/Play Pro entitlements sync via users/{uid}/entitlement/current and workspaces/{workspaceId}.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Pro & Sync")
        }
    }
}
