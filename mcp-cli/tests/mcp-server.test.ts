import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { describe, expect, it } from "vitest";
import { createMcpServer } from "../src/mcp.js";

describe("MCP Server integration", () => {
  it("exposes all 5 tools and executes dry-run launch_deeplink & run_collection over MCP protocol", async () => {
    const server = createMcpServer();
    const client = new Client({
      name: "test-client",
      version: "1.0.0",
    });

    const [clientTransport, serverTransport] =
      InMemoryTransport.createLinkedPair();
    await Promise.all([
      server.connect(serverTransport),
      client.connect(clientTransport),
    ]);

    const toolsResult = await client.listTools();
    const toolNames = toolsResult.tools.map((t) => t.name).sort();
    expect(toolNames).toEqual([
      "extract_manifest_deeplinks",
      "launch_deeplink",
      "run_collection",
      "trace_redirects",
      "validate_domain_links",
    ]);

    const launchRes = await client.callTool({
      name: "launch_deeplink",
      arguments: {
        uri: "myapp://profile/42",
        mode: "dry-run",
        intentConfig: {
          targetPackage: "com.example.app",
        },
      },
    });

    const parsedLaunch = JSON.parse(
      (launchRes.content[0] as { type: "text"; text: string }).text,
    );
    expect(parsedLaunch.success).toBe(true);
    expect(parsedLaunch.mode).toBe("dry-run");
    expect(parsedLaunch.adbCommand).toContain("-p com.example.app");

    const runRes = await client.callTool({
      name: "run_collection",
      arguments: {
        mode: "dry-run",
        envName: "Staging",
        collectionJson: {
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
              name: "Smoke",
              items: [
                {
                  title: "Home",
                  uri: "https://{{host}}/home",
                  isFavorite: false,
                },
              ],
            },
          ],
        },
      },
    });

    const parsedRun = JSON.parse(
      (runRes.content[0] as { type: "text"; text: string }).text,
    );
    expect(parsedRun.passed).toBe(1);
    expect(parsedRun.failed).toBe(0);
    expect(parsedRun.results[0].resolvedUri).toBe("https://staging.example.com/home");

    await client.close();
    await server.close();
  });
});
