import SwiftUI
import Core

struct AasaDiagnosticsView: View {
    @EnvironmentObject private var appModel: CompanionAppModel

    @State private var domainOrUrl: String = "https://example.com/product/42?utm_source=ios"
    @State private var expectedAppId: String = ""
    @State private var expectedAndroidPackage: String = "com.simdea.deeplinktester"
    @State private var isLoading: Bool = false
    @State private var aasaResult: AasaValidationResult?
    @State private var assetLinksResult: AssetLinksValidationResult?
    @State private var redirectTrace: RedirectTraceResult?
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("Target Domain or URL") {
                    TextField("https://example.com/path", text: $domainOrUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(.system(.body, design: .monospaced))

                    TextField("Expected iOS App ID (TEAM.bundle.id)", text: $expectedAppId)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    TextField("Expected Android Package", text: $expectedAndroidPackage)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    Button {
                        Task { await runDiagnostics() }
                    } label: {
                        if isLoading {
                            ProgressView()
                                .frame(maxWidth: .infinity)
                        } else {
                            Label("Run Cross-Platform Diagnostics", systemImage: "waveform.path.ecg")
                                .frame(maxWidth: .infinity)
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(isLoading || domainOrUrl.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                if let errorMessage {
                    Section("Error") {
                        Text(errorMessage)
                            .foregroundStyle(.red)
                    }
                }

                if let aasaResult {
                    Section("Apple App Site Association (AASA)") {
                        ForEach(aasaResult.checks, id: \.id) { check in
                            DiagnosticCheckRow(check: check)
                        }
                        if !aasaResult.apps.isEmpty {
                            ForEach(aasaResult.apps, id: \.appId) { app in
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(app.appId)
                                        .font(.system(.subheadline, design: .monospaced))
                                        .fontWeight(.semibold)
                                    Text("Components: \(app.components.count) • Legacy paths: \(app.paths.count)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }

                if let assetLinksResult {
                    Section("Android Asset Links (assetlinks.json)") {
                        ForEach(assetLinksResult.checks, id: \.id) { check in
                            DiagnosticCheckRow(check: check)
                        }
                    }
                }

                if let redirectTrace {
                    Section("Redirect Trace (\(redirectTrace.totalHops) hops)") {
                        ForEach(Array(redirectTrace.hops.enumerated()), id: \.offset) { _, hop in
                            VStack(alignment: .leading, spacing: 4) {
                                Text("#\(hop.hopIndex + 1) • \(hop.hintType.name) • HTTP \(hop.statusCode?.stringValue ?? "-")")
                                    .font(.caption)
                                    .fontWeight(.semibold)
                                Text(hop.url)
                                    .font(.system(.caption2, design: .monospaced))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }

                    let utm = redirectTrace.aggregatedAttribution.utm
                    if !utm.isEmpty {
                        Section("Decoded Attribution (UTM)") {
                            ForEach(utm.keys.sorted(), id: \.self) { key in
                                LabeledContent(key, value: utm[key] ?? "")
                            }
                        }
                    }
                }
            }
            .navigationTitle("AASA & App Links")
            .onAppear {
                if !appModel.pendingUri.isEmpty {
                    domainOrUrl = appModel.pendingUri
                }
            }
        }
    }

    private func runDiagnostics() async {
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }

        let target = domainOrUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let appIdFilter = expectedAppId.trimmingCharacters(in: .whitespacesAndNewlines)
        let pkgFilter = expectedAndroidPackage.trimmingCharacters(in: .whitespacesAndNewlines)

        do {
            async let aasa = appModel.aasaValidator.validate(
                domainOrUrl: target,
                expectedAppId: appIdFilter.isEmpty ? nil : appIdFilter,
                testedUrlPath: target,
                timeoutMs: 10_000
            )
            async let assetLinks = appModel.assetLinksValidator.validate(
                domainOrUrl: target,
                expectedPackage: pkgFilter.isEmpty ? nil : pkgFilter,
                expectedSha256: nil,
                timeoutMs: 10_000
            )
            async let trace = appModel.redirectTracer.trace(
                url: target,
                preset: .iosSafari,
                maxHops: 12,
                timeoutMs: 10_000
            )

            self.aasaResult = try await aasa
            self.assetLinksResult = try await assetLinks
            self.redirectTrace = try await trace
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct DiagnosticCheckRow: View {
    let check: ValidationCheck

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: iconName)
                .foregroundStyle(iconColor)
            VStack(alignment: .leading, spacing: 2) {
                Text(check.label)
                    .font(.subheadline)
                    .fontWeight(.medium)
                Text(check.details)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var iconName: String {
        switch check.status {
        case .pass: return "checkmark.circle.fill"
        case .warn: return "exclamationmark.triangle.fill"
        case .fail: return "xmark.octagon.fill"
        default: return "info.circle"
        }
    }

    private var iconColor: Color {
        switch check.status {
        case .pass: return .green
        case .warn: return .orange
        case .fail: return .red
        default: return .secondary
        }
    }
}
