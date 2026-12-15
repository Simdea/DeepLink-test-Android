import { readFile, readdir, stat } from "node:fs/promises";
import path from "node:path";
import { XMLParser } from "fast-xml-parser";
import type {
  CollectionSpec,
  DeepLinkBundleV2,
  DeepLinkItem,
  EnvironmentSpec,
} from "../schema/collection.js";

export interface ExtractManifestInput {
  projectPath?: string;
  manifestPath?: string;
  navGraphPaths?: string[];
  infoPlistPath?: string;
  packageNameOverride?: string;
}

export interface ExtractionSummary {
  manifestFilesScanned: string[];
  navGraphFilesScanned: string[];
  infoPlistFilesScanned: string[];
  totalLinksExtracted: number;
  collectionsCount: number;
}

export interface ExtractManifestResult {
  bundle: DeepLinkBundleV2;
  summary: ExtractionSummary;
}

interface DataTag {
  scheme?: string;
  host?: string;
  port?: string;
  path?: string;
  pathPrefix?: string;
  pathPattern?: string;
  pathSuffix?: string;
  mimeType?: string;
}

const xmlParser = new XMLParser({
  ignoreAttributes: false,
  attributeNamePrefix: "@_",
  allowBooleanAttributes: true,
  isArray: (tagName) =>
    [
      "activity",
      "activity-alias",
      "intent-filter",
      "action",
      "category",
      "data",
      "navigation",
      "fragment",
      "composable",
      "dialog",
      "deepLink",
      "dict",
      "array",
      "string",
      "key",
    ].includes(tagName),
});

function asArray<T>(val: T | T[] | undefined): T[] {
  if (val === undefined || val === null) return [];
  return Array.isArray(val) ? val : [val];
}

function getAttr(
  node: Record<string, unknown>,
  ...names: string[]
): string | undefined {
  for (const name of names) {
    const val = node[`@_${name}`];
    if (typeof val === "string") return val;
    if (typeof val === "number" || typeof val === "boolean") return String(val);
  }
  return undefined;
}

function cleanPathPattern(rawPath: string): string {
  return rawPath
    .replace(/\.\*/g, "sample")
    .replace(/\*/g, "sample")
    .replace(/\{([^}]+)\}/g, "{{$1}}");
}

function buildUrisFromDataTags(dataTags: DataTag[]): string[] {
  const schemes = new Set<string>();
  const hosts: Array<{ host: string; port?: string }> = [];
  const paths = new Set<string>();

  for (const tag of dataTags) {
    if (tag.scheme) schemes.add(tag.scheme);
    if (tag.host) {
      hosts.push({ host: tag.host, port: tag.port });
    }
    if (tag.path) paths.add(cleanPathPattern(tag.path));
    if (tag.pathPrefix) {
      const cleaned = cleanPathPattern(tag.pathPrefix);
      paths.add(cleaned.endsWith("/") ? `${cleaned}item` : `${cleaned}/item`);
    }
    if (tag.pathPattern) paths.add(cleanPathPattern(tag.pathPattern));
    if (tag.pathSuffix) {
      const cleaned = cleanPathPattern(tag.pathSuffix);
      paths.add(cleaned.startsWith("/") ? cleaned : `/${cleaned}`);
    }
  }

  if (schemes.size === 0) return [];

  const uniqueHosts = Array.from(
    new Map(
      hosts.map((h) => [`${h.host}:${h.port ?? ""}`, h]),
    ).values(),
  );
  const pathList = paths.size > 0 ? Array.from(paths) : [""];
  const uris = new Set<string>();

  for (const scheme of schemes) {
    if (uniqueHosts.length === 0) {
      if (paths.size === 0) {
        uris.add(`${scheme}://`);
      } else {
        for (const p of pathList) {
          const normalized = p.startsWith("/") ? p : `/${p}`;
          uris.add(`${scheme}://${normalized.replace(/^\/+/, "")}`);
        }
      }
    } else {
      for (const h of uniqueHosts) {
        const hostName = h.host.startsWith("*.") ? h.host.replace("*.", "app.") : h.host;
        const authority = h.port ? `${hostName}:${h.port}` : hostName;
        for (const p of pathList) {
          const normalizedPath = p
            ? p.startsWith("/")
              ? p
              : `/${p}`
            : "";
          uris.add(`${scheme}://${authority}${normalizedPath}`);
        }
      }
    }
  }

  return Array.from(uris);
}

export function extractFromAndroidManifestXml(
  xmlContent: string,
  packageNameOverride?: string,
): {
  packageName?: string;
  collections: CollectionSpec[];
  hosts: string[];
} {
  const parsed = xmlParser.parse(xmlContent) as Record<string, unknown>;
  const manifest = parsed.manifest as Record<string, unknown> | undefined;
  if (!manifest) {
    return { collections: [], hosts: [] };
  }

  const pkg =
    packageNameOverride ?? getAttr(manifest, "package") ?? undefined;
  const application = manifest.application as Record<string, unknown> | undefined;
  if (!application) {
    return { packageName: pkg, collections: [], hosts: [] };
  }

  const components = [
    ...asArray(application.activity as Record<string, unknown>[]),
    ...asArray(application["activity-alias"] as Record<string, unknown>[]),
  ];

  const collections: CollectionSpec[] = [];
  const discoveredHosts = new Set<string>();

  for (const comp of components) {
    const rawName = getAttr(comp, "android:name", "name") ?? "UnknownActivity";
    const shortName = rawName.split(".").filter(Boolean).pop() ?? rawName;
    const filters = asArray(comp["intent-filter"] as Record<string, unknown>[]);
    const items: DeepLinkItem[] = [];
    const seenUris = new Set<string>();

    for (const filter of filters) {
      const actions = asArray(filter.action as Record<string, unknown>[])
        .map((a) => getAttr(a, "android:name", "name"))
        .filter((a): a is string => Boolean(a));
      const categories = asArray(filter.category as Record<string, unknown>[])
        .map((c) => getAttr(c, "android:name", "name"))
        .filter((c): c is string => Boolean(c));

      const dataNodes = asArray(filter.data as Record<string, unknown>[]);
      if (dataNodes.length === 0) continue;

      const dataTags: DataTag[] = dataNodes.map((d) => {
        const host = getAttr(d, "android:host", "host");
        if (host && !host.includes("*")) {
          discoveredHosts.add(host);
        }
        return {
          scheme: getAttr(d, "android:scheme", "scheme"),
          host,
          port: getAttr(d, "android:port", "port"),
          path: getAttr(d, "android:path", "path"),
          pathPrefix: getAttr(d, "android:pathPrefix", "pathPrefix"),
          pathPattern: getAttr(d, "android:pathPattern", "pathPattern"),
          pathSuffix: getAttr(d, "android:pathSuffix", "pathSuffix"),
          mimeType: getAttr(d, "android:mimeType", "mimeType"),
        };
      });

      const uris = buildUrisFromDataTags(dataTags);
      const primaryAction =
        actions.find((a) => a === "android.intent.action.VIEW") ??
        actions[0] ??
        "android.intent.action.VIEW";
      const mimeType = dataTags.find((t) => t.mimeType)?.mimeType;

      const targetComponent =
        pkg && rawName.startsWith(".")
          ? `${pkg}/${rawName}`
          : pkg && !rawName.includes("/") && rawName.includes(".")
            ? `${pkg}/${rawName}`
            : pkg && !rawName.includes("/")
              ? `${pkg}/.${rawName}`
              : undefined;

      for (const uri of uris) {
        if (seenUris.has(uri)) continue;
        seenUris.add(uri);

        items.push({
          title: `${shortName}: ${uri}`,
          uri,
          isFavorite: false,
          intentConfig: {
            action: primaryAction,
            ...(categories.length > 0 ? { categories } : {}),
            ...(pkg ? { targetPackage: pkg } : {}),
            ...(targetComponent ? { targetComponent } : {}),
            ...(mimeType ? { mimeType } : {}),
          },
        });
      }
    }

    if (items.length > 0) {
      collections.push({
        name: shortName,
        items,
      });
    }
  }

  return {
    packageName: pkg,
    collections,
    hosts: Array.from(discoveredHosts),
  };
}

export function extractFromNavGraphXml(
  xmlContent: string,
  graphName: string,
  packageName?: string,
): { items: DeepLinkItem[]; hosts: string[]; placeholders: string[] } {
  const parsed = xmlParser.parse(xmlContent) as Record<string, unknown>;
  const items: DeepLinkItem[] = [];
  const hosts = new Set<string>();
  const placeholders = new Set<string>();
  const seenUris = new Set<string>();

  const walk = (node: unknown, currentDestination?: string) => {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) {
      for (const item of node) walk(item, currentDestination);
      return;
    }

    const rec = node as Record<string, unknown>;
    const destId = getAttr(rec, "android:id", "id")?.replace(/^@\+?id\//, "");
    const nextDest = destId ?? currentDestination;

    if ("deepLink" in rec) {
      for (const dl of asArray(rec.deepLink as Record<string, unknown>[])) {
        const rawUri = getAttr(dl, "app:uri", "uri");
        if (!rawUri) continue;

        const templateUri = rawUri.replace(/\{([a-zA-Z0-9_.-]+)\}/g, (_, key: string) => {
          placeholders.add(key);
          return `{{${key}}}`;
        });

        try {
          const parsedUrl = new URL(templateUri.replace(/\{\{|\}\}/g, ""));
          if (parsedUrl.host && /^https?:/i.test(templateUri)) {
            hosts.add(parsedUrl.host);
          }
        } catch {
          // ignore non-standard template URLs
        }

        if (!seenUris.has(templateUri)) {
          seenUris.add(templateUri);
          items.push({
            title: nextDest ? `${nextDest} (${graphName})` : `${graphName}: ${templateUri}`,
            uri: templateUri,
            isFavorite: false,
            ...(packageName ? { intentConfig: { targetPackage: packageName } } : {}),
          });
        }
      }
    }

    for (const [k, v] of Object.entries(rec)) {
      if (k.startsWith("@_") || k === "deepLink") continue;
      walk(v, nextDest);
    }
  };

  walk(parsed);

  return {
    items,
    hosts: Array.from(hosts),
    placeholders: Array.from(placeholders),
  };
}

export function extractFromInfoPlistXml(
  xmlContent: string,
): { items: DeepLinkItem[] } {
  const parsed = xmlParser.parse(xmlContent) as Record<string, unknown>;
  const plist = parsed.plist as Record<string, unknown> | undefined;
  const rootDict = asArray(plist?.dict as Record<string, unknown>[])[0];
  if (!rootDict) return { items: [] };

  const items: DeepLinkItem[] = [];
  const seen = new Set<string>();

  // Scan all string values inside nested dicts/arrays under CFBundleURLSchemes
  const rawMatches = xmlContent.matchAll(
    /<key>\s*CFBundleURLSchemes\s*<\/key>\s*<array>([\s\S]*?)<\/array>/gi,
  );
  for (const match of rawMatches) {
    const inner = match[1] ?? "";
    const stringMatches = inner.matchAll(/<string>\s*([^<]+?)\s*<\/string>/gi);
    for (const sMatch of stringMatches) {
      const scheme = sMatch[1]?.trim();
      if (scheme && !seen.has(scheme)) {
        seen.add(scheme);
        items.push({
          title: `iOS URL Scheme: ${scheme}`,
          uri: `${scheme}://`,
          isFavorite: false,
        });
      }
    }
  }

  return { items };
}

async function pathExists(p: string): Promise<boolean> {
  try {
    await stat(p);
    return true;
  } catch {
    return false;
  }
}

async function discoverProjectFiles(projectPath: string): Promise<{
  manifests: string[];
  navGraphs: string[];
  infoPlists: string[];
}> {
  const manifests: string[] = [];
  const navGraphs: string[] = [];
  const infoPlists: string[] = [];

  const ignoredDirs = new Set([
    "node_modules",
    ".git",
    "build",
    ".gradle",
    "dist",
    "DerivedData",
  ]);

  const walk = async (dir: string, depth: number) => {
    if (depth > 7) return;
    let entries;
    try {
      entries = await readdir(dir, { withFileTypes: true });
    } catch {
      return;
    }

    for (const entry of entries) {
      if (ignoredDirs.has(entry.name)) continue;
      const fullPath = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        await walk(fullPath, depth + 1);
      } else if (entry.isFile()) {
        if (entry.name === "AndroidManifest.xml") {
          manifests.push(fullPath);
        } else if (
          entry.name.endsWith(".xml") &&
          fullPath.includes(`${path.sep}navigation${path.sep}`)
        ) {
          navGraphs.push(fullPath);
        } else if (entry.name === "Info.plist") {
          infoPlists.push(fullPath);
        }
      }
    }
  };

  await walk(projectPath, 0);
  return { manifests, navGraphs, infoPlists };
}

export async function extractManifestDeeplinks(
  input: ExtractManifestInput,
): Promise<ExtractManifestResult> {
  const manifestFiles: string[] = [];
  const navGraphFiles: string[] = [];
  const infoPlistFiles: string[] = [];

  if (input.manifestPath) {
    manifestFiles.push(path.resolve(input.manifestPath));
  }
  if (input.navGraphPaths) {
    for (const p of input.navGraphPaths) {
      navGraphFiles.push(path.resolve(p));
    }
  }
  if (input.infoPlistPath) {
    infoPlistFiles.push(path.resolve(input.infoPlistPath));
  }

  if (input.projectPath) {
    const resolvedProject = path.resolve(input.projectPath);
    if (!(await pathExists(resolvedProject))) {
      throw new Error(`Project path does not exist: ${resolvedProject}`);
    }
    const discovered = await discoverProjectFiles(resolvedProject);
    for (const m of discovered.manifests) {
      if (!manifestFiles.includes(m)) manifestFiles.push(m);
    }
    for (const n of discovered.navGraphs) {
      if (!navGraphFiles.includes(n)) navGraphFiles.push(n);
    }
    for (const p of discovered.infoPlists) {
      if (!infoPlistFiles.includes(p)) infoPlistFiles.push(p);
    }
  }

  if (
    manifestFiles.length === 0 &&
    navGraphFiles.length === 0 &&
    infoPlistFiles.length === 0
  ) {
    throw new Error(
      "No AndroidManifest.xml, navigation XML, or Info.plist files found to extract.",
    );
  }

  const collections: CollectionSpec[] = [];
  let detectedPackage = input.packageNameOverride;
  const discoveredHosts = new Set<string>();
  const discoveredPlaceholders = new Set<string>();

  for (const manifestFile of manifestFiles) {
    const xml = await readFile(manifestFile, "utf8");
    const extracted = extractFromAndroidManifestXml(
      xml,
      input.packageNameOverride,
    );
    if (!detectedPackage && extracted.packageName) {
      detectedPackage = extracted.packageName;
    }
    extracted.hosts.forEach((h) => discoveredHosts.add(h));
    collections.push(...extracted.collections);
  }

  for (const navFile of navGraphFiles) {
    const xml = await readFile(navFile, "utf8");
    const graphName = path.basename(navFile, ".xml");
    const extracted = extractFromNavGraphXml(xml, graphName, detectedPackage);
    extracted.hosts.forEach((h) => discoveredHosts.add(h));
    extracted.placeholders.forEach((p) => discoveredPlaceholders.add(p));
    if (extracted.items.length > 0) {
      collections.push({
        name: `Navigation: ${graphName}`,
        items: extracted.items,
      });
    }
  }

  for (const plistFile of infoPlistFiles) {
    const xml = await readFile(plistFile, "utf8");
    const extracted = extractFromInfoPlistXml(xml);
    if (extracted.items.length > 0) {
      collections.push({
        name: "iOS URL Schemes",
        items: extracted.items,
      });
    }
  }

  const envVariables = [
    ...(detectedPackage
      ? [{ key: "pkg", value: detectedPackage, isSecret: false }]
      : []),
    ...(Array.from(discoveredHosts)[0]
      ? [{ key: "host", value: Array.from(discoveredHosts)[0]!, isSecret: false }]
      : []),
    ...Array.from(discoveredPlaceholders).map((key) => ({
      key,
      value: `sample_${key}`,
      isSecret: false,
    })),
  ];

  const environments: EnvironmentSpec[] =
    envVariables.length > 0
      ? [{ name: "Default", variables: envVariables }]
      : [];

  const totalLinksExtracted = collections.reduce(
    (sum, c) => sum + c.items.length,
    0,
  );

  return {
    bundle: {
      schemaVersion: 2,
      exportedAt: new Date().toISOString(),
      environments,
      collections,
    },
    summary: {
      manifestFilesScanned: manifestFiles,
      navGraphFilesScanned: navGraphFiles,
      infoPlistFilesScanned: infoPlistFiles,
      totalLinksExtracted,
      collectionsCount: collections.length,
    },
  };
}
