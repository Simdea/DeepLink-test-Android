import { describe, expect, it } from "vitest";
import {
  fromAdbCommand,
  toAdbCommand,
  toAdbExecArgs,
} from "../src/core/adb-codec.js";
import {
  redactSecrets,
  resolveDeeplink,
  resolveTemplate,
  toVariableMap,
} from "../src/core/template-resolver.js";
import {
  DeepLinkBundleV2Schema,
  parseCollectionBundle,
} from "../src/schema/collection.js";
import { normalizeIntentConfig } from "../src/schema/intent.js";

describe("AdbCommandCodec", () => {
  it("round-trips complex URIs, flags, component, and all typed extras", () => {
    const config = normalizeIntentConfig({
      action: "android.intent.action.VIEW",
      categories: ["android.intent.category.BROWSABLE"],
      flags: ["FLAG_ACTIVITY_NEW_TASK", "FLAG_ACTIVITY_CLEAR_TOP"],
      targetComponent: "com.example.app/.DeepLinkActivity",
      extras: [
        { key: "title", type: "STRING", value: "Hello & Welcome" },
        { key: "count", type: "INT", value: "42" },
        { key: "ts", type: "LONG", value: "1734278400000" },
        { key: "promo", type: "BOOLEAN", value: "true" },
        { key: "score", type: "FLOAT", value: "9.5" },
        { key: "fallback", type: "URI", value: "https://example.com/fb?x=1&y=2" },
      ],
    });

    const uri = "https://example.com/product/123?utm_source=test&ref=a b";
    const cmd = toAdbCommand(uri, config, "emulator-5554");
    expect(cmd).toContain("adb -s emulator-5554 shell am start");
    expect(cmd).toContain("-n com.example.app/.DeepLinkActivity");
    expect(cmd).toContain("-f 0x14000000");

    const parsed = fromAdbCommand(cmd);
    expect(parsed.serial).toBe("emulator-5554");
    expect(parsed.uri).toBe(uri);
    expect(parsed.config.action).toBe("android.intent.action.VIEW");
    expect(parsed.config.categories).toEqual(["android.intent.category.BROWSABLE"]);
    expect(parsed.config.flags).toContain("FLAG_ACTIVITY_NEW_TASK");
    expect(parsed.config.flags).toContain("FLAG_ACTIVITY_CLEAR_TOP");
    expect(parsed.config.targetComponent).toBe("com.example.app/.DeepLinkActivity");
    expect(parsed.config.extras).toEqual(config.extras);
  });

  it("produces single shell-quoted command arg for execFile", () => {
    const args = toAdbExecArgs(
      "myapp://cart?a=1&b=2",
      normalizeIntentConfig({ targetPackage: "com.example" }),
    );
    expect(args[0]).toBe("shell");
    expect(args[1]).toContain("'myapp://cart?a=1&b=2'");
  });

  it("throws on malformed quotes in adb command", () => {
    expect(() => fromAdbCommand(`adb shell am start -d "unterminated`)).toThrow(
      /unterminated/i,
    );
  });
});

describe("TemplateResolver & CollectionBundleV2", () => {
  it("resolves variables, built-in tokens, Intent extras, and redacts secrets", () => {
    const vars = toVariableMap(
      [
        { key: "host", value: "staging.example.com", isSecret: false },
        { key: "pkg", value: "com.example.staging", isSecret: false },
        { key: "auth_token", value: "sec_live_98765", isSecret: true },
      ],
      { flavor: "staging" },
    );

    const resolved = resolveDeeplink(
      "https://{{host}}/cart?token={{auth_token}}&t={{$timestamp}}&id={{$uuid}}",
      normalizeIntentConfig({
        targetPackage: "com.example.{{flavor}}",
        extras: [{ key: "bearer", type: "STRING", value: "Bearer {{auth_token}}" }],
      }),
      vars,
      {
        now: () => 1_700_000_000_000,
        uuid: () => "11111111-2222-3333-4444-555555555555",
      },
    );

    expect(resolved.uri.resolved).toBe(
      "https://staging.example.com/cart?token=sec_live_98765&t=1700000000&id=11111111-2222-3333-4444-555555555555",
    );
    expect(resolved.intentConfig.targetPackage).toBe("com.example.staging");
    expect(resolved.intentConfig.extras[0]?.value).toBe("Bearer sec_live_98765");
    expect(resolved.containsSecrets).toBe(true);
    expect(resolved.missingKeys).toEqual([]);

    const redacted = redactSecrets(resolved.uri.resolved, vars);
    expect(redacted).not.toContain("sec_live_98765");
    expect(redacted).toContain("token=***");
  });

  it("reports missing keys without mutating placeholder", () => {
    const res = resolveTemplate("https://{{host}}/{{missing_id}}", {});
    expect(res.resolved).toBe("https://{{host}}/{{missing_id}}");
    expect(res.missingKeys).toEqual(["host", "missing_id"]);
  });

  it("validates deeplink-collection.json v2 schema and supports legacy v1 fallback", () => {
    const v2 = {
      schemaVersion: 2,
      exportedAt: "2026-12-15T16:00:00Z",
      environments: [
        {
          name: "Staging",
          variables: [
            { key: "host", value: "staging.example.com", isSecret: false },
          ],
        },
      ],
      collections: [
        {
          name: "Checkout",
          items: [
            {
              title: "Open Cart",
              uri: "https://{{host}}/cart",
              isFavorite: true,
              intentConfig: { targetPackage: "com.example.staging" },
            },
          ],
        },
      ],
    };

    expect(DeepLinkBundleV2Schema.parse(v2).collections).toHaveLength(1);

    const legacyV1 = [
      {
        deeplink: { link: "myapp://home", title: "Home", isFavorite: true },
        collections: [{ name: "Core" }],
      },
    ];
    const upgraded = parseCollectionBundle(legacyV1);
    expect(upgraded.schemaVersion).toBe(2);
    expect(upgraded.collections[0]?.name).toBe("Core");
    expect(upgraded.collections[0]?.items[0]?.uri).toBe("myapp://home");
  });
});
