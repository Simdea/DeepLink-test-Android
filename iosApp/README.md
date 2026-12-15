# DeepLink Tester — iOS Companion App (`iosApp/`)

Native SwiftUI companion app sharing `:core` (`Core.xcframework`) across Android and iOS.

## Features
- **Link & Universal Link Tester (`LinkTesterView.swift`):** Launches custom URL schemes and `https://` Universal Links via `UIApplication.shared.open`, resolves `{{variable}}` templates with `TemplateResolver`, validates URIs with `UriValidator`, pastes from `UIPasteboard`, and scans Web QR Test Sheets via `VisionKit.DataScannerViewController`.
- **AASA, Asset Links & Redirect Diagnostics (`AasaDiagnosticsView.swift`):** Reuses `:core`'s `AasaValidator`, `AssetLinksValidator`, `RedirectTracer`, and `AttributionDecoder` powered by Ktor `Darwin` engine (`CoreHttpInspectorClient`).
- **Cross-Platform Entitlements (`StoreKitManager.swift`):** Implements StoreKit 2 for `supporter_ad_free`, `pro_monthly`, and `pro_annual`, syncing verified purchases to the `verifyApplePurchase` Firebase Cloud Function (`users/{uid}/entitlement/current`).

## Building on macOS / Xcode

1. **Build the KMP XCFramework:**
   ```bash
   ./gradlew :core:assembleCoreXCFramework
   ```
   Output artifact:
   `core/build/XCFrameworks/release/Core.xcframework` (or `debug/` via `:core:assembleCoreDebugXCFramework`).

2. **Create / Open the Xcode Project:**
   - Create an iOS App target (`DeepLinkTester`, minimum deployment iOS 16.0+) and add the Swift files under `iosApp/DeepLinkTester/`.
   - Drag `Core.xcframework` into **Frameworks, Libraries, and Embedded Content** (`Do Not Embed`, since `isStatic = true`).
   - Add `NSCameraUsageDescription` to `Info.plist` for QR scanning.
   - Add Associated Domains (`applinks:deeplinktester.app`) and URL Type (`deeplinktester://`) to handle `"Open in DeepLink Tester"` links from the Web QR Test Sheet.

3. **Firebase & StoreKit 2 Setup:**
   - Add Firebase iOS SDK (`FirebaseAuth`, `FirebaseFirestore`, `FirebaseFunctions`) via Swift Package Manager and place `GoogleService-Info.plist` in the app target.
   - Create a local StoreKit Configuration file in Xcode with product IDs `supporter_ad_free` (Non-Consumable), `pro_monthly` (Auto-Renewable), and `pro_annual` (Auto-Renewable).
