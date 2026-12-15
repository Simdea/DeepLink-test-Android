import { describe, expect, it } from "vitest";
import {
  decodeAttribution,
  traceRedirects,
} from "../src/tools/trace-redirects.js";
import { validateDomainLinks } from "../src/tools/validate-domain-links.js";

function mockResponse(
  status: number,
  body: string,
  headers: Record<string, string> = {},
): Response {
  return new Response(body, {
    status,
    headers,
  });
}

describe("validateDomainLinks", () => {
  it("passes valid assetlinks.json and AASA with modern components matching", async () => {
    const validFingerprint =
      "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99";

    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url.endsWith("/.well-known/assetlinks.json")) {
        return mockResponse(
          200,
          JSON.stringify([
            {
              relation: ["delegate_permission/common.handle_all_urls"],
              target: {
                namespace: "android_app",
                package_name: "com.example.app",
                sha256_cert_fingerprints: [validFingerprint],
              },
            },
          ]),
          { "content-type": "application/json; charset=utf-8" },
        );
      }
      if (url.endsWith("/.well-known/apple-app-site-association")) {
        return mockResponse(
          200,
          JSON.stringify({
            applinks: {
              details: [
                {
                  appIDs: ["TEAM123.com.example.ios"],
                  components: [
                    { "/": "/admin/*", exclude: true },
                    { "/": "/product/*" },
                  ],
                },
              ],
            },
          }),
          { "content-type": "application/json" },
        );
      }
      return mockResponse(404, "Not found");
    };

    const result = await validateDomainLinks(
      {
        domainOrUrl: "https://shop.example.com/product/42",
        packageName: "com.example.app",
        sha256Fingerprint: validFingerprint,
        bundleId: "com.example.ios",
      },
      { fetchFn: fakeFetch },
    );

    expect(result.domain).toBe("shop.example.com");
    expect(result.overallStatus).toBe("PASS");
    expect(result.assetLinks.status).toBe("PASS");
    expect(result.aasa.status).toBe("PASS");
    expect(result.aasa.apps[0]?.matchesTestedUrl).toBe(true);
  });

  it("fails assetlinks.json when served behind a 301 redirect and warns on AASA root fallback", async () => {
    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url.endsWith("/.well-known/assetlinks.json")) {
        return mockResponse(301, "", {
          location: "https://www.example.com/.well-known/assetlinks.json",
        });
      }
      if (url.endsWith("/.well-known/apple-app-site-association")) {
        return mockResponse(404, "Not found");
      }
      if (url.endsWith("/apple-app-site-association")) {
        return mockResponse(
          200,
          JSON.stringify({
            applinks: {
              details: [
                {
                  appID: "TEAM.com.example.app",
                  paths: ["NOT /private/*", "/items/*"],
                },
              ],
            },
          }),
          { "content-type": "application/json" },
        );
      }
      return mockResponse(404, "");
    };

    const result = await validateDomainLinks(
      {
        domainOrUrl: "example.com",
        testPath: "/private/settings",
      },
      { fetchFn: fakeFetch },
    );

    expect(result.overallStatus).toBe("FAIL");
    expect(result.assetLinks.status).toBe("FAIL");
    expect(result.aasa.usedRootFallback).toBe(true);
    expect(result.aasa.apps[0]?.matchesTestedUrl).toBe(false);
  });
});

describe("traceRedirects & decodeAttribution", () => {
  it("traces multi-hop chain, HTTPS downgrade, query diff, and custom-scheme handoff", async () => {
    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url.startsWith("https://go.example.com/offer")) {
        return mockResponse(302, "", {
          location:
            "http://legacy.example.com/landing?utm_source=email&utm_campaign=winter&adj_t=abc123",
        });
      }
      if (url.startsWith("http://legacy.example.com/landing")) {
        return mockResponse(
          200,
          '<html><head><meta http-equiv="refresh" content="0;url=myapp://promo?af_dp=myapp%3A%2F%2Fitem%2F99&pid=meta"></head></html>',
          { "content-type": "text/html" },
        );
      }
      return mockResponse(404, "");
    };

    const trace = await traceRedirects(
      { url: "https://go.example.com/offer?utm_source=email&temp=1" },
      { fetchFn: fakeFetch },
    );

    expect(trace.hasHttpsDowngrade).toBe(true);
    expect(trace.loopDetected).toBe(false);
    expect(trace.customSchemeHandoff).toBe(
      "myapp://promo?af_dp=myapp%3A%2F%2Fitem%2F99&pid=meta",
    );
    expect(trace.hops.length).toBeGreaterThanOrEqual(3);
    expect(trace.hops[1]?.droppedParams).toContain("temp");
    expect(trace.hops[1]?.addedParams).toContain("adj_t");
    expect(trace.aggregatedAttribution.utm.utm_campaign).toBe("winter");
    expect(trace.aggregatedAttribution.adjust.adj_t).toBe("abc123");
    expect(trace.aggregatedAttribution.appsflyer.pid).toBe("meta");
  });

  it("detects redirect loops cleanly", async () => {
    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url === "https://loop.example.com/a") {
        return mockResponse(302, "", { location: "https://loop.example.com/b" });
      }
      return mockResponse(302, "", { location: "https://loop.example.com/a" });
    };

    const trace = await traceRedirects(
      { url: "https://loop.example.com/a" },
      { fetchFn: fakeFetch },
    );

    expect(trace.loopDetected).toBe(true);
    expect(trace.hops[trace.hops.length - 1]?.hintType).toBe("loop_detected");
  });

  it("decodes Branch, AppsFlyer, Adjust, UTM, and double-encoded nested URLs", () => {
    const url =
      "https://app.link/abc?utm_source=newsletter&$deeplink_path=cart%2Fopen&~channel=crm&link=https%253A%252F%252Fshop.example.com%252Fp%253Futm_medium%253Dcpc";
    const decoded = decodeAttribution(url);

    expect(decoded.utm.utm_source).toBe("newsletter");
    expect(decoded.branch["$deeplink_path"]).toBe("cart/open");
    expect(decoded.branch["~channel"]).toBe("crm");
    expect(decoded.doubleEncodedFlags).toContain("param:link");
    expect(decoded.nestedUrls[0]?.utm.utm_medium).toBe("cpc");
  });
});
