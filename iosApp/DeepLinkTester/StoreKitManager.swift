import Foundation
import StoreKit
import Core

/// StoreKit 2 manager handling `supporter_ad_free`, `pro_monthly`, and `pro_annual`,
/// and forwarding signed JWS transactions to the `verifyApplePurchase` Cloud Function
/// so Pro entitlements stay synchronized across Android and iOS.
@MainActor
final class StoreKitManager: ObservableObject {
    static let supporterProductId = BillingSkus.shared.SUPPORTER_AD_FREE
    static let proMonthlyProductId = BillingSkus.shared.PRO_MONTHLY
    static let proAnnualProductId = BillingSkus.shared.PRO_ANNUAL

    static let allProductIds: [String] = [
        supporterProductId,
        proMonthlyProductId,
        proAnnualProductId,
    ]

    @Published private(set) var products: [Product] = []
    @Published private(set) var purchasedProductIds: Set<String> = []
    @Published private(set) var isPurchasing: Bool = false
    @Published private(set) var statusMessage: String?

    private var updatesTask: Task<Void, Never>?
    private let verificationEndpointUrl: URL?

    init(verificationEndpointUrl: URL? = nil) {
        self.verificationEndpointUrl = verificationEndpointUrl
        self.updatesTask = listenForTransactions()
    }

    deinit {
        updatesTask?.cancel()
    }

    var isProOrTeam: Bool {
        purchasedProductIds.contains(Self.proMonthlyProductId) ||
            purchasedProductIds.contains(Self.proAnnualProductId)
    }

    var activeTierLabel: String {
        if isProOrTeam { return "PRO" }
        if purchasedProductIds.contains(Self.supporterProductId) { return "SUPPORTER" }
        return "FREE"
    }

    func loadProducts() async {
        do {
            let loaded = try await Product.products(for: Self.allProductIds)
            self.products = loaded.sorted { $0.price < $1.price }
        } catch {
            self.statusMessage = "Failed to load StoreKit products: \(error.localizedDescription)"
        }
    }

    func purchase(_ product: Product) async {
        isPurchasing = true
        defer { isPurchasing = false }

        do {
            let result = try await product.purchase()
            switch result {
            case .success(let verification):
                let transaction = try checkVerified(verification)
                purchasedProductIds.insert(transaction.productID)
                await syncWithBackend(verification: verification, transaction: transaction)
                await transaction.finish()
                statusMessage = "Activated \(product.displayName)."
            case .userCancelled:
                statusMessage = "Purchase cancelled."
            case .pending:
                statusMessage = "Purchase is pending approval."
            @unknown default:
                statusMessage = "Unknown StoreKit purchase state."
            }
        } catch {
            statusMessage = "Purchase failed: \(error.localizedDescription)"
        }
    }

    func restorePurchases() async {
        do {
            try await AppStore.sync()
            await refreshEntitlements()
            statusMessage = "Restored App Store purchases."
        } catch {
            statusMessage = "Restore failed: \(error.localizedDescription)"
        }
    }

    func refreshEntitlements() async {
        var activeIds = Set<String>()
        for await result in Transaction.currentEntitlements {
            if case .verified(let transaction) = result, transaction.revocationDate == nil {
                activeIds.insert(transaction.productID)
            }
        }
        purchasedProductIds = activeIds
    }

    private func listenForTransactions() -> Task<Void, Never> {
        Task.detached { [weak self] in
            for await result in Transaction.updates {
                guard let self else { return }
                if case .verified(let transaction) = result {
                    await self.handleVerifiedUpdate(verification: result, transaction: transaction)
                    await transaction.finish()
                }
            }
        }
    }

    private func handleVerifiedUpdate(
        verification: VerificationResult<Transaction>,
        transaction: Transaction
    ) async {
        if transaction.revocationDate != nil {
            purchasedProductIds.remove(transaction.productID)
        } else {
            purchasedProductIds.insert(transaction.productID)
        }
        await syncWithBackend(verification: verification, transaction: transaction)
    }

    private func checkVerified<T>(_ result: VerificationResult<T>) throws -> T {
        switch result {
        case .verified(let safe):
            return safe
        case .unverified(_, let error):
            throw error
        }
    }

    /// Posts StoreKit 2 transaction proof to Firebase Cloud Function `verifyApplePurchase`.
    private func syncWithBackend(
        verification: VerificationResult<Transaction>,
        transaction: Transaction
    ) async {
        guard let endpoint = verificationEndpointUrl else { return }
        let payload: [String: Any] = [
            "data": [
                "productId": transaction.productID,
                "transactionId": String(transaction.id),
                "originalTransactionId": String(transaction.originalID),
                "signedTransactionInfo": verification.jwsRepresentation,
                "expiresAtEpochMs": transaction.expirationDate.map { Int64($0.timeIntervalSince1970 * 1000) } as Any,
                "environment": transaction.environment.rawValue,
            ]
        ]

        guard let body = try? JSONSerialization.data(withJSONObject: payload) else { return }
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = body
        _ = try? await URLSession.shared.data(for: request)
    }
}
