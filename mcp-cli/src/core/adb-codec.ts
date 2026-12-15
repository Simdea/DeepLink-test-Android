import {
  normalizeIntentConfig,
  type ExtraType,
  type IntentConfig,
  type IntentExtra,
} from "../schema/intent.js";

export const INTENT_FLAG_VALUES: Record<string, number> = {
  FLAG_ACTIVITY_NEW_TASK: 0x10000000,
  FLAG_ACTIVITY_SINGLE_TOP: 0x20000000,
  FLAG_ACTIVITY_CLEAR_TOP: 0x04000000,
  FLAG_ACTIVITY_NO_HISTORY: 0x40000000,
  FLAG_ACTIVITY_CLEAR_TASK: 0x00008000,
  FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS: 0x00800000,
  FLAG_ACTIVITY_REORDER_TO_FRONT: 0x00020000,
  FLAG_ACTIVITY_BROUGHT_TO_FRONT: 0x00400000,
  FLAG_GRANT_READ_URI_PERMISSION: 0x00000001,
  FLAG_GRANT_WRITE_URI_PERMISSION: 0x00000002,
};

const EXTRA_TYPE_TO_FLAG: Record<ExtraType, string> = {
  STRING: "--es",
  INT: "--ei",
  LONG: "--el",
  BOOLEAN: "--ez",
  FLOAT: "--ef",
  URI: "--eu",
};

const FLAG_TO_EXTRA_TYPE: Record<string, ExtraType> = {
  "--es": "STRING",
  "--ei": "INT",
  "--el": "LONG",
  "--ez": "BOOLEAN",
  "--ef": "FLOAT",
  "--eu": "URI",
};

/**
 * POSIX single-quote escaping safe for both host shells and Android's /system/bin/sh.
 */
export function shellQuote(value: string): string {
  if (/^[a-zA-Z0-9_./:@%+=,-]+$/.test(value)) {
    return value;
  }
  return `'${value.replace(/'/g, "'\\''")}'`;
}

export function encodeIntentFlags(flags: string[]): number {
  let mask = 0;
  for (const flag of flags) {
    const trimmed = flag.trim();
    if (!trimmed) continue;
    if (trimmed in INTENT_FLAG_VALUES) {
      mask |= INTENT_FLAG_VALUES[trimmed]!;
    } else if (/^0x[0-9a-fA-F]+$/.test(trimmed)) {
      mask |= Number.parseInt(trimmed, 16);
    } else if (/^\d+$/.test(trimmed)) {
      mask |= Number.parseInt(trimmed, 10);
    }
  }
  return mask >>> 0;
}

export function decodeIntentFlags(mask: number): string[] {
  const result: string[] = [];
  let remaining = mask >>> 0;
  for (const [name, bit] of Object.entries(INTENT_FLAG_VALUES)) {
    if ((remaining & bit) === bit) {
      result.push(name);
      remaining &= ~bit;
    }
  }
  if (remaining !== 0) {
    result.push(`0x${remaining.toString(16)}`);
  }
  return result;
}

/**
 * Builds the tokens following `adb shell` (i.e. `am start ...`) as a raw string array.
 */
export function buildAmStartTokens(
  uri: string,
  configInput?: IntentConfig,
): string[] {
  const config = normalizeIntentConfig(configInput);
  const tokens: string[] = ["am", "start"];

  if (config.action) {
    tokens.push("-a", config.action);
  }
  if (uri) {
    tokens.push("-d", uri);
  }
  if (config.mimeType) {
    tokens.push("-t", config.mimeType);
  }
  for (const category of config.categories) {
    if (category.trim()) {
      tokens.push("-c", category.trim());
    }
  }
  if (config.targetComponent) {
    tokens.push("-n", config.targetComponent);
  } else if (config.targetPackage) {
    tokens.push("-p", config.targetPackage);
  }

  const flagMask = encodeIntentFlags(config.flags);
  if (flagMask !== 0) {
    tokens.push("-f", `0x${flagMask.toString(16)}`);
  }

  for (const extra of config.extras) {
    const flag = EXTRA_TYPE_TO_FLAG[extra.type] ?? "--es";
    tokens.push(flag, extra.key, extra.value);
  }

  return tokens;
}

/**
 * Formats a human-readable, copy-pasteable `adb shell am start ...` command string.
 */
export function toAdbCommand(
  uri: string,
  configInput?: IntentConfig,
  serial?: string,
): string {
  const prefix = serial ? ["adb", "-s", shellQuote(serial), "shell"] : ["adb", "shell"];
  const amTokens = buildAmStartTokens(uri, configInput).map(shellQuote);
  return [...prefix, ...amTokens].join(" ");
}

/**
 * Builds argv for `execFile("adb", args)`.
 * Because `adb shell` joins arguments with spaces and passes them to `/system/bin/sh -c`,
 * we pass the properly quoted `am start ...` command as a single shell argument.
 */
export function toAdbExecArgs(
  uri: string,
  configInput?: IntentConfig,
  serial?: string,
): string[] {
  const amCommand = buildAmStartTokens(uri, configInput)
    .map(shellQuote)
    .join(" ");
  return serial ? ["-s", serial, "shell", amCommand] : ["shell", amCommand];
}

export interface ParsedAdbCommand {
  serial?: string;
  uri: string;
  config: IntentConfig;
}

export function tokenizeShellCommand(input: string): string[] {
  const tokens: string[] = [];
  let current = "";
  let inSingle = false;
  let inDouble = false;
  let escaped = false;
  let hasToken = false;

  for (let i = 0; i < input.length; i++) {
    const ch = input[i]!;
    if (escaped) {
      current += ch;
      escaped = false;
      hasToken = true;
      continue;
    }

    if (inSingle) {
      if (ch === "'") {
        inSingle = false;
      } else {
        current += ch;
      }
      hasToken = true;
      continue;
    }

    if (inDouble) {
      if (ch === "\\") {
        escaped = true;
      } else if (ch === '"') {
        inDouble = false;
      } else {
        current += ch;
      }
      hasToken = true;
      continue;
    }

    if (ch === "\\") {
      escaped = true;
      hasToken = true;
      continue;
    }
    if (ch === "'") {
      inSingle = true;
      hasToken = true;
      continue;
    }
    if (ch === '"') {
      inDouble = true;
      hasToken = true;
      continue;
    }
    if (/\s/.test(ch)) {
      if (hasToken) {
        tokens.push(current);
        current = "";
        hasToken = false;
      }
      continue;
    }
    current += ch;
    hasToken = true;
  }

  if (escaped || inSingle || inDouble) {
    throw new Error("Malformed adb command: unterminated quote or escape.");
  }
  if (hasToken) {
    tokens.push(current);
  }
  return tokens;
}

export function fromAdbCommand(command: string): ParsedAdbCommand {
  const rawTokens = tokenizeShellCommand(command.trim());
  if (rawTokens.length === 0) {
    throw new Error("Empty adb command.");
  }

  let idx = 0;
  let serial: string | undefined;

  if (rawTokens[idx] === "adb") {
    idx++;
  }
  if (rawTokens[idx] === "-s") {
    serial = rawTokens[idx + 1];
    if (!serial) throw new Error("Missing serial after -s.");
    idx += 2;
  }
  if (rawTokens[idx] === "shell") {
    idx++;
  }

  // Handle single-string `adb shell 'am start ...'` invocation
  let tokens = rawTokens.slice(idx);
  if (tokens.length === 1 && tokens[0]!.startsWith("am ")) {
    tokens = tokenizeShellCommand(tokens[0]!);
  }

  if (tokens[0] === "am") {
    tokens = tokens.slice(1);
  }
  if (tokens[0] === "start" || tokens[0] === "start-activity") {
    tokens = tokens.slice(1);
  }

  let uri = "";
  let action = "android.intent.action.VIEW";
  const categories: string[] = [];
  let flags: string[] = [];
  let targetPackage: string | null = null;
  let targetComponent: string | null = null;
  let mimeType: string | null = null;
  const extras: IntentExtra[] = [];

  for (let i = 0; i < tokens.length; i++) {
    const token = tokens[i]!;
    const next = () => {
      const val = tokens[++i];
      if (val === undefined) {
        throw new Error(`Missing argument for flag ${token}`);
      }
      return val;
    };

    switch (token) {
      case "-a":
        action = next();
        break;
      case "-d":
        uri = next();
        break;
      case "-t":
        mimeType = next();
        break;
      case "-c":
        categories.push(next());
        break;
      case "-p":
        targetPackage = next();
        break;
      case "-n":
        targetComponent = next();
        break;
      case "-f": {
        const rawMask = next();
        const mask = rawMask.startsWith("0x")
          ? Number.parseInt(rawMask, 16)
          : Number.parseInt(rawMask, 10);
        if (Number.isNaN(mask)) {
          throw new Error(`Invalid intent flag mask: ${rawMask}`);
        }
        flags = decodeIntentFlags(mask);
        break;
      }
      case "--grant-read-uri-permission":
        if (!flags.includes("FLAG_GRANT_READ_URI_PERMISSION")) {
          flags.push("FLAG_GRANT_READ_URI_PERMISSION");
        }
        break;
      case "--grant-write-uri-permission":
        if (!flags.includes("FLAG_GRANT_WRITE_URI_PERMISSION")) {
          flags.push("FLAG_GRANT_WRITE_URI_PERMISSION");
        }
        break;
      default: {
        if (token in FLAG_TO_EXTRA_TYPE) {
          const key = next();
          const value = next();
          extras.push({
            key,
            type: FLAG_TO_EXTRA_TYPE[token]!,
            value,
          });
        } else if (!token.startsWith("-") && !uri) {
          // Positional URI or component fallback
          uri = token;
        }
        break;
      }
    }
  }

  return {
    ...(serial ? { serial } : {}),
    uri,
    config: {
      action,
      categories,
      flags,
      targetPackage,
      targetComponent,
      mimeType,
      extras,
    },
  };
}
