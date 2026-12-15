import { WebSocketServer } from "ws";
import { afterEach, describe, expect, it } from "vitest";
import { launchDeeplink, listAdbDevices } from "../src/tools/launch-deeplink.js";
import { runCollection } from "../src/tools/run-collection.js";

const serversToClose: WebSocketServer[] = [];

afterEach(async () => {
  while (serversToClose.length > 0) {
    const srv = serversToClose.pop()!;
    await new Promise<void>((resolve) => srv.close(() => resolve()));
  }
});

describe("launchDeeplink & runCollection", () => {
  it("parses successful adb am start output with component", async () => {
    const result = await launchDeeplink(
      {
        uri: "https://example.com/item/42",
        intentConfig: { targetPackage: "com.example.app" },
        serial: "emulator-5554",
      },
      {
        execFn: async (_file, args) => {
          expect(args[0]).toBe("-s");
          expect(args[1]).toBe("emulator-5554");
          return {
            stdout:
              "Starting: Intent { act=android.intent.action.VIEW dat=https://example.com/... pkg=com.example.app cmp=com.example.app/.DeepLinkActivity }\n",
            stderr: "",
          };
        },
      },
    );

    expect(result.success).toBe(true);
    expect(result.status).toBe("launched");
    expect(result.resolvedPackage).toBe("com.example.app");
    expect(result.resolvedComponent).toBe("com.example.app/.DeepLinkActivity");
  });

  it("classifies no_matching_handler and security_blocked errors", async () => {
    const noHandler = await launchDeeplink(
      { uri: "unknownscheme://open" },
      {
        execFn: async () => ({
          stdout:
            "Starting: Intent { act=android.intent.action.VIEW dat=unknownscheme://open }\nError: Activity not started, unable to resolve Intent { act=android.intent.action.VIEW dat=unknownscheme://open flg=0x10000000 }\n",
          stderr: "",
        }),
      },
    );
    expect(noHandler.success).toBe(false);
    expect(noHandler.status).toBe("no_matching_handler");

    const secBlocked = await launchDeeplink(
      { uri: "myapp://secret" },
      {
        execFn: async () => ({
          stdout: "",
          stderr:
            "java.lang.SecurityException: Permission Denial: starting Intent from null not exported from uid 10123",
        }),
      },
    );
    expect(secBlocked.success).toBe(false);
    expect(secBlocked.status).toBe("security_blocked");
  });

  it("lists connected adb devices", async () => {
    const devices = await listAdbDevices(async () => ({
      stdout:
        "List of devices attached\nemulator-5554\tdevice product:sdk_gphone64_x86_64 model:Pixel_8 device:emu64xa transport_id:1\n",
      stderr: "",
    }));
    expect(devices).toHaveLength(1);
    expect(devices[0]).toEqual({
      serial: "emulator-5554",
      state: "device",
      product: "sdk_gphone64_x86_64",
      model: "Pixel_8",
      device: "emu64xa",
      transportId: "1",
    });
  });

  it("launches via paired LAN WebSocket server", async () => {
    const wss = new WebSocketServer({ port: 0 });
    serversToClose.push(wss);

    const address = wss.address();
    if (!address || typeof address === "string") {
      throw new Error("Unexpected WSS address");
    }

    wss.on("connection", (ws) => {
      ws.on("message", (raw) => {
        const msg = JSON.parse(raw.toString("utf8")) as {
          type: string;
          pin?: string;
          uri: string;
        };
        if (msg.type === "launch_deeplink" && msg.pin === "123456") {
          ws.send(
            JSON.stringify({
              success: true,
              status: "launched",
              resolvedPackage: "com.simdea.deeplinktester",
              resolvedComponent: "com.simdea.deeplinktester/.MainActivity",
            }),
          );
        } else {
          ws.send(
            JSON.stringify({
              success: false,
              status: "lan_error",
              error: "Invalid PIN",
            }),
          );
        }
      });
    });

    const ok = await launchDeeplink({
      uri: "myapp://checkout",
      mode: "lan",
      lanUrl: `ws://127.0.0.1:${address.port}`,
      pin: "123456",
    });
    expect(ok.success).toBe(true);
    expect(ok.mode).toBe("lan");
    expect(ok.resolvedComponent).toBe("com.simdea.deeplinktester/.MainActivity");
  });

  it("executes a v2 collection with {{var}} substitution, secret redaction, and strictEnv checks", async () => {
    const bundle = {
      schemaVersion: 2,
      exportedAt: "2026-12-15T16:00:00Z",
      environments: [
        {
          name: "Staging",
          variables: [
            { key: "host", value: "staging.example.com", isSecret: false },
            { key: "pkg", value: "com.example.staging", isSecret: false },
            { key: "auth_token", value: "super_secret_xyz", isSecret: true },
          ],
        },
      ],
      collections: [
        {
          name: "Checkout",
          items: [
            {
              title: "Open Cart",
              uri: "https://{{host}}/cart?token={{auth_token}}",
              isFavorite: true,
              intentConfig: { targetPackage: "{{pkg}}" },
            },
            {
              title: "Broken Var",
              uri: "https://{{host}}/order/{{missing_order_id}}",
              isFavorite: false,
            },
          ],
        },
      ],
    };

    const launchedUris: string[] = [];
    const summary = await runCollection(
      {
        collectionJson: bundle,
        envName: "Staging",
        mode: "adb",
      },
      {
        execFn: async (_file, args) => {
          launchedUris.push(args[1] ?? "");
          return {
            stdout: "Starting: Intent { cmp=com.example.staging/.MainActivity }",
            stderr: "",
          };
        },
      },
    );

    expect(summary.total).toBe(2);
    expect(summary.passed).toBe(1);
    expect(summary.failed).toBe(1);
    // Secret value was actually sent to adb, but redacted in output report
    expect(launchedUris[0]).toContain("token=super_secret_xyz");
    expect(summary.results[0]?.resolvedUri).toBe(
      "https://staging.example.com/cart?token=***",
    );
    expect(summary.results[0]?.launchResult?.adbCommand).not.toContain(
      "super_secret_xyz",
    );
    expect(summary.results[1]?.passed).toBe(false);
    expect(summary.results[1]?.missingVariables).toEqual(["missing_order_id"]);
  });
});
