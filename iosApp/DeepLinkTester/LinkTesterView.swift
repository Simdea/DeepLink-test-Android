import SwiftUI
import UIKit
import Core
#if canImport(VisionKit)
import VisionKit
#endif

struct LinkTesterView: View {
    @EnvironmentObject private var appModel: CompanionAppModel

    @State private var rawUri: String = "https://example.com/product/{{product_id}}?utm_source=ios_qa"
    @State private var sampleVarKey: String = "product_id"
    @State private var sampleVarValue: String = "sku_42"
    @State private var launchStatus: String?
    @State private var isScannerPresented: Bool = false

    private var resolvedUri: ResolvedTemplate {
        let vars: [String: EnvironmentVariableValue] = sampleVarKey.trimmingCharacters(in: .whitespaces).isEmpty
            ? [:]
            : [sampleVarKey: EnvironmentVariableValue(value: sampleVarValue, isSecret: false)]
        return TemplateResolver.shared.resolve(
            template: rawUri,
            variables: vars,
            maskSecrets: false,
            nowMillis: { Int64(Date().timeIntervalSince1970 * 1000) },
            uuidProvider: { UUID().uuidString }
        )
    }

    private var validationResult: UriValidationResult {
        UriValidator.shared.validate(uri: rawUri, allowTemplates: true)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let notice = appModel.lastIncomingNotice {
                    Section {
                        Text(notice)
                            .font(.caption)
                            .foregroundStyle(.blue)
                    }
                }

                Section("Deep Link or Universal Link") {
                    TextEditor(text: $rawUri)
                        .frame(minHeight: 88)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(.system(.body, design: .monospaced))

                    HStack {
                        Button {
                            if let clip = UIPasteboard.general.string, !clip.isEmpty {
                                rawUri = clip
                            }
                        } label: {
                            Label("Paste", systemImage: "doc.on.clipboard")
                        }

                        Spacer()

                        Button {
                            isScannerPresented = true
                        } label: {
                            Label("Scan QR", systemImage: "qrcode.viewfinder")
                        }
                    }

                    validationBadge
                }

                Section("Environment Variable Quick Override") {
                    HStack {
                        TextField("Key", text: $sampleVarKey)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Text("=")
                            .foregroundStyle(.secondary)
                        TextField("Value", text: $sampleVarValue)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }

                    VStack(alignment: .leading, spacing: 4) {
                        Text("Resolved Preview")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(resolvedUri.resolved)
                            .font(.system(.footnote, design: .monospaced))
                            .textSelection(.enabled)
                    }
                }

                Section {
                    Button {
                        launchResolvedLink()
                    } label: {
                        Label("Open in Target App", systemImage: "arrow.up.forward.app.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(validationResult is UriValidationResult.Invalid)

                    Button {
                        appModel.pendingUri = resolvedUri.resolved
                        appModel.selectedTab = 1
                    } label: {
                        Label("Inspect AASA & Redirects", systemImage: "magnifyingglass")
                            .frame(maxWidth: .infinity)
                    }
                }

                if let launchStatus {
                    Section("Last Launch Result") {
                        Text(launchStatus)
                            .font(.footnote)
                    }
                }
            }
            .navigationTitle("Link Tester")
            .onChange(of: appModel.pendingUri) { _, newValue in
                if !newValue.isEmpty {
                    rawUri = newValue
                }
            }
            .sheet(isPresented: $isScannerPresented) {
                QrScannerSheet { scannedValue in
                    rawUri = scannedValue
                    isScannerPresented = false
                }
            }
        }
    }

    @ViewBuilder
    private var validationBadge: some View {
        switch validationResult {
        case is UriValidationResult.Valid:
            Label("Valid RFC 3986 URI / Template", systemImage: "checkmark.circle.fill")
                .font(.caption)
                .foregroundStyle(.green)
        case let invalid as UriValidationResult.Invalid:
            Label(invalid.reason, systemImage: "exclamationmark.triangle.fill")
                .font(.caption)
                .foregroundStyle(.red)
        default:
            EmptyView()
        }
    }

    private func launchResolvedLink() {
        let targetString = resolvedUri.resolved.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: targetString) else {
            launchStatus = "Invalid resolved URL: \(targetString)"
            return
        }
        UIApplication.shared.open(url, options: [:]) { success in
            Task { @MainActor in
                launchStatus = success
                    ? "Opened \(targetString) via UIApplication.shared.open"
                    : "No iOS handler accepted \(targetString) (check LSApplicationQueriesSchemes or Universal Link association)."
            }
        }
    }
}

private struct QrScannerSheet: View {
    let onScanned: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                #if canImport(VisionKit)
                if #available(iOS 16.0, *), DataScannerViewController.isSupported, DataScannerViewController.isAvailable {
                    VisionQrScannerRepresentable(onScanned: onScanned)
                } else {
                    scannerUnavailableView
                }
                #else
                scannerUnavailableView
                #endif
            }
            .navigationTitle("Scan Test Sheet QR")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }

    private var scannerUnavailableView: some View {
        ContentUnavailableView(
            "Camera Scanner Unavailable",
            systemImage: "qrcode.viewfinder",
            description: Text("Run on a physical iOS device with NSCameraUsageDescription configured to scan Web QR Test Sheets.")
        )
    }
}

#if canImport(VisionKit)
@available(iOS 16.0, *)
private struct VisionQrScannerRepresentable: UIViewControllerRepresentable {
    let onScanned: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onScanned: onScanned)
    }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .balanced,
            recognizesMultipleItems: false,
            isHighlightingEnabled: true
        )
        vc.delegate = context.coordinator
        try? vc.startScanning()
        return vc
    }

    func updateUIViewController(_ uiViewController: DataScannerViewController, context: Context) {}

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let onScanned: (String) -> Void
        private var didEmit = false

        init(onScanned: @escaping (String) -> Void) {
            self.onScanned = onScanned
        }

        func dataScanner(_ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            guard !didEmit else { return }
            for item in addedItems {
                if case .barcode(let barcode) = item, let payload = barcode.payloadStringValue {
                    didEmit = true
                    dataScanner.stopScanning()
                    onScanned(payload)
                    return
                }
            }
        }
    }
}
#endif
