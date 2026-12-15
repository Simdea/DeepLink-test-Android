import { execFile } from "node:child_process";
import { promisify } from "node:util";
import WebSocket from "ws";
import { toAdbCommand, toAdbExecArgs } from "../core/adb-codec.js";
import {
  normalizeIntentConfig,
  type IntentConfigInput,
} from "../schema/intent.js";

const execFileAsync = promisify(execFile);

export type ExecFileFn = (
  file: string,
  args: string[],
  options?: { timeout?: number },
) => Promise<{ stdout: string; stderr: string }>;

export interface LaunchDeeplinkInput {
  uri: string;
  intentConfig?: IntentConfigInput;
  mode?: "adb" | "lan" | "dry-run";
  serial?: string;
  lanUrl?: string;
  pin?: string;
  timeoutMs?: number;
}

export interface LaunchDeeplinkResult {
  success: boolean;
  mode: "adb" | "lan" | "dry-run";
  status:
    | "launched"
    | "brought_to_front"
    | "no_matching_handler"
    | "security_blocked"
    | "device_error"
    | "lan_error"
    | "dry_run";
  uri: string;
  adbCommand: string;
  resolvedPackage?: string;
  resolvedComponent?: string;
  stdout?: string;
  stderr?: string;
  error?: string;
  latencyMs: number;
}

export interface AdbDeviceInfo {
  serial: string;
  state: string;
  model?: string;
  product?: string;
  device?: string;
  transportId?: string;
}

const defaultExecFile: ExecFileFn = async (file, args, options) => {
  const result = await execFileAsync(file, args, {
    timeout: options?.timeout ?? 15_000,
    maxBuffer: 1024 * 1024,
  });
  return {
    stdout: result.stdout ?? "",
    stderr: result.stderr ?? "",
  };
};

export async function listAdbDevices(
  execFn: ExecFileFn = defaultExecFile,
): Promise<AdbDeviceInfo[]> {
  const { stdout } = await execFn("adb", ["devices", "-l"]);
  const lines = stdout.split(/\r?\n/).slice(1);
  const devices: AdbDeviceInfo[] = [];

  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    const parts = trimmed.split(/\s+/);
    const serial = parts[0];
    const state = parts[1];
    if (!serial || !state) continue;

    const info: AdbDeviceInfo = { serial, state };
    for (const token of parts.slice(2)) {
      const [k, v] = token.split(":");
      if (k === "model" && v) info.model = v;
      if (k === "product" && v) info.product = v;
      if (k === "device" && v) info.device = v;
      if (k === "transport_id" && v) info.transportId = v;
    }
    devices.push(info);
  }
  return devices;
}

export function parseAmStartOutput(
  stdout: string,
  stderr: string,
): Pick<
  LaunchDeeplinkResult,
  "success" | "status" | "resolvedPackage" | "resolvedComponent" | "error"
> {
  const combined = `${stdout}\n${stderr}`.trim();

  if (/java\.lang\.SecurityException/i.test(combined)) {
    return {
      success: false,
      status: "security_blocked",
      error: combined,
    };
  }

  if (
    /Error:\s*Activity not started,\s*unable to resolve Intent/i.test(combined) ||
    /Error:\s*Activity class .* does not exist/i.test(combined) ||
    /No Activity found to handle Intent/i.test(combined)
  ) {
    return {
      success: false,
      status: "no_matching_handler",
      error: combined,
    };
  }

  if (/^Error:/m.test(combined)) {
    return {
      success: false,
      status: "device_error",
      error: combined,
    };
  }

  const cmpMatch = combined.match(/cmp=([^\s}]+)/);
  const resolvedComponent = cmpMatch?.[1];
  const resolvedPackage = resolvedComponent?.split("/")[0];

  if (/Warning:\s*Activity not started,\s*its current task has been brought to the front/i.test(combined)) {
    return {
      success: true,
      status: "brought_to_front",
      ...(resolvedPackage ? { resolvedPackage } : {}),
      ...(resolvedComponent ? { resolvedComponent } : {}),
    };
  }

  return {
    success: true,
    status: "launched",
    ...(resolvedPackage ? { resolvedPackage } : {}),
    ...(resolvedComponent ? { resolvedComponent } : {}),
  };
}

export async function launchDeeplink(
  input: LaunchDeeplinkInput,
  deps: { execFn?: ExecFileFn } = {},
): Promise<LaunchDeeplinkResult> {
  const start = Date.now();
  const config = normalizeIntentConfig(input.intentConfig);
  const mode = input.mode ?? (input.lanUrl ? "lan" : "adb");
  const adbCommand = toAdbCommand(input.uri, config, input.serial);
  const timeoutMs = input.timeoutMs ?? 15_000;

  if (mode === "dry-run") {
    return {
      success: true,
      mode: "dry-run",
      status: "dry_run",
      uri: input.uri,
      adbCommand,
      latencyMs: Date.now() - start,
    };
  }

  if (mode === "lan") {
    if (!input.lanUrl) {
      return {
        success: false,
        mode: "lan",
        status: "lan_error",
        uri: input.uri,
        adbCommand,
        error: "lanUrl (e.g. ws://192.168.1.42:8765) is required when mode is 'lan'.",
        latencyMs: Date.now() - start,
      };
    }

    return await launchViaLanWebSocket({
      uri: input.uri,
      config,
      adbCommand,
      lanUrl: input.lanUrl,
      pin: input.pin,
      timeoutMs,
      startedAt: start,
    });
  }

  const execFn = deps.execFn ?? defaultExecFile;
  const args = toAdbExecArgs(input.uri, config, input.serial);

  try {
    const { stdout, stderr } = await execFn("adb", args, {
      timeout: timeoutMs,
    });
    const parsed = parseAmStartOutput(stdout, stderr);
    return {
      ...parsed,
      mode: "adb",
      uri: input.uri,
      adbCommand,
      stdout: stdout.trim(),
      stderr: stderr.trim(),
      latencyMs: Date.now() - start,
    };
  } catch (err) {
    const errorObj = err as {
      message?: string;
      stdout?: string;
      stderr?: string;
      code?: string;
    };
    const stdout = errorObj.stdout?.trim() ?? "";
    const stderr = errorObj.stderr?.trim() ?? "";
    const msg =
      errorObj.code === "ENOENT"
        ? "adb binary not found in PATH. Install Android platform-tools or use --mode lan."
        : stderr || stdout || errorObj.message || String(err);

    return {
      success: false,
      mode: "adb",
      status: "device_error",
      uri: input.uri,
      adbCommand,
      stdout,
      stderr,
      error: msg,
      latencyMs: Date.now() - start,
    };
  }
}

interface LanLaunchParams {
  uri: string;
  config: ReturnType<typeof normalizeIntentConfig>;
  adbCommand: string;
  lanUrl: string;
  pin?: string;
  timeoutMs: number;
  startedAt: number;
}

function launchViaLanWebSocket(
  params: LanLaunchParams,
): Promise<LaunchDeeplinkResult> {
  return new Promise((resolve) => {
    let settled = false;
    const finish = (result: LaunchDeeplinkResult) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try {
        ws.close();
      } catch {
        // ignore close errors
      }
      resolve(result);
    };

    const ws = new WebSocket(params.lanUrl, {
      handshakeTimeout: params.timeoutMs,
    });

    const timer = setTimeout(() => {
      finish({
        success: false,
        mode: "lan",
        status: "lan_error",
        uri: params.uri,
        adbCommand: params.adbCommand,
        error: `LAN WebSocket request timed out after ${params.timeoutMs}ms.`,
        latencyMs: Date.now() - params.startedAt,
      });
    }, params.timeoutMs);

    ws.on("open", () => {
      const payload = {
        type: "launch_deeplink",
        ...(params.pin ? { pin: params.pin } : {}),
        uri: params.uri,
        intentConfig: params.config,
      };
      ws.send(JSON.stringify(payload));
    });

    ws.on("message", (data) => {
      try {
        const text = typeof data === "string" ? data : data.toString("utf8");
        const parsed = JSON.parse(text) as {
          success?: boolean;
          status?: string;
          resolvedPackage?: string;
          resolvedComponent?: string;
          error?: string;
        };

        const mappedStatus = mapLanStatus(parsed.status, parsed.success);
        finish({
          success: Boolean(parsed.success),
          mode: "lan",
          status: mappedStatus,
          uri: params.uri,
          adbCommand: params.adbCommand,
          ...(parsed.resolvedPackage
            ? { resolvedPackage: parsed.resolvedPackage }
            : {}),
          ...(parsed.resolvedComponent
            ? { resolvedComponent: parsed.resolvedComponent }
            : {}),
          ...(parsed.error ? { error: parsed.error } : {}),
          latencyMs: Date.now() - params.startedAt,
        });
      } catch (err) {
        finish({
          success: false,
          mode: "lan",
          status: "lan_error",
          uri: params.uri,
          adbCommand: params.adbCommand,
          error: `Invalid JSON response from LAN device: ${(err as Error).message}`,
          latencyMs: Date.now() - params.startedAt,
        });
      }
    });

    ws.on("error", (err) => {
      finish({
        success: false,
        mode: "lan",
        status: "lan_error",
        uri: params.uri,
        adbCommand: params.adbCommand,
        error: `LAN WebSocket error: ${err.message}`,
        latencyMs: Date.now() - params.startedAt,
      });
    });

    ws.on("close", (code, reason) => {
      if (!settled) {
        finish({
          success: false,
          mode: "lan",
          status: "lan_error",
          uri: params.uri,
          adbCommand: params.adbCommand,
          error: `LAN WebSocket closed before response (code ${code}: ${reason.toString("utf8") || "no reason"})`,
          latencyMs: Date.now() - params.startedAt,
        });
      }
    });
  });
}

function mapLanStatus(
  rawStatus: string | undefined,
  success: boolean | undefined,
): LaunchDeeplinkResult["status"] {
  switch (rawStatus) {
    case "launched":
    case "brought_to_front":
    case "no_matching_handler":
    case "security_blocked":
    case "device_error":
    case "lan_error":
      return rawStatus;
    default:
      return success ? "launched" : "lan_error";
  }
}
