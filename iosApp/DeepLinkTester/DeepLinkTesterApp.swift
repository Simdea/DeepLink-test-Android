import SwiftUI
import Core

@main
struct DeepLinkTesterApp: App {
    @StateObject private var storeKitManager = StoreKitManager()
    @StateObject private var appModel = CompanionAppModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(storeKitManager)
                .environmentObject(appModel)
                .onOpenURL { url in
                    appModel.handleIncomingUrl(url)
                }
        }
    }
}

/// Shared ObservableObject bridging KMP `:core` services and incoming deep links into SwiftUI views.
@MainActor
final class CompanionAppModel: ObservableObject {
    @Published var pendingUri: String = ""
    @Published var activeCollectionId: String?
    @Published var activeWorkspaceId: String?
    @Published var selectedTab: Int = 0
    @Published var lastIncomingNotice: String?

    let httpClient: CoreHttpInspectorClient
    let redirectTracer: RedirectTracer
    let aasaValidator: AasaValidator
    let assetLinksValidator: AssetLinksValidator

    init() {
        let client = CoreHttpInspectorClient(
            manualRedirectClient: PlatformHttpClientKt.createPlatformHttpClient(followRedirects: false),
            autoRedirectClient: PlatformHttpClientKt.createPlatformHttpClient(followRedirects: true),
            ownsClients: true
        )
        self.httpClient = client
        self.redirectTracer = RedirectTracer(httpClient: client)
        self.aasaValidator = AasaValidator(httpClient: client)
        self.assetLinksValidator = AssetLinksValidator(httpClient: client)
    }

    func handleIncomingUrl(_ url: URL) {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            pendingUri = url.absoluteString
            selectedTab = 0
            return
        }

        let queryItems = components.queryItems ?? []
        if let targetUrl = queryItems.first(where: { $0.name == "url" || $0.name == "uri" })?.value,
           !targetUrl.isEmpty {
            pendingUri = targetUrl
            selectedTab = 0
            lastIncomingNotice = "Loaded target link from deep link."
            return
        }

        if let workspace = queryItems.first(where: { $0.name == "workspace" })?.value,
           let collection = queryItems.first(where: { $0.name == "collection" })?.value {
            activeWorkspaceId = workspace
            activeCollectionId = collection
            selectedTab = 0
            lastIncomingNotice = "Opened shared collection \(collection) in workspace \(workspace)."
            return
        }

        pendingUri = url.absoluteString
        selectedTab = 0
    }
}
