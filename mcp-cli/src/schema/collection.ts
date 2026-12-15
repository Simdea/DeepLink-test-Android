import { z } from "zod";
import { IntentConfigInputSchema, IntentConfigSchema } from "./intent.js";

export const EnvironmentVariableSchema = z.object({
  key: z.string().min(1),
  value: z.string().default(""),
  isSecret: z.boolean().default(false),
});

export type EnvironmentVariable = z.infer<typeof EnvironmentVariableSchema>;

export const EnvironmentSpecSchema = z.object({
  name: z.string().min(1),
  variables: z.array(EnvironmentVariableSchema).default([]),
});

export type EnvironmentSpec = z.infer<typeof EnvironmentSpecSchema>;

export const DeepLinkItemSchema = z.object({
  title: z.string().optional(),
  uri: z.string().min(1),
  isFavorite: z.boolean().default(false),
  intentConfig: IntentConfigInputSchema.optional(),
});

export type DeepLinkItem = z.infer<typeof DeepLinkItemSchema>;

export const CollectionSpecSchema = z.object({
  name: z.string().min(1),
  items: z.array(DeepLinkItemSchema).default([]),
});

export type CollectionSpec = z.infer<typeof CollectionSpecSchema>;

export const DeepLinkBundleV2Schema = z.object({
  schemaVersion: z.literal(2),
  exportedAt: z.string(),
  environments: z.array(EnvironmentSpecSchema).default([]),
  collections: z.array(CollectionSpecSchema).default([]),
});

export type DeepLinkBundleV2 = z.infer<typeof DeepLinkBundleV2Schema>;

// Legacy v1 formats for backward compatibility
const LegacyV1DeeplinkSchema = z.object({
  link: z.string().min(1),
  title: z.string().optional(),
  isFavorite: z.boolean().optional(),
  intentConfigJson: z.string().nullable().optional(),
});

const LegacyV1CollectionItemSchema = z.object({
  deeplink: LegacyV1DeeplinkSchema,
  collections: z.array(z.object({ name: z.string() })).default([]),
});

/**
 * Parses either a deeplink-collection.json v2 bundle or legacy v1 arrays
 * into a normalized DeepLinkBundleV2 object.
 */
export function parseCollectionBundle(raw: unknown): DeepLinkBundleV2 {
  if (
    raw &&
    typeof raw === "object" &&
    !Array.isArray(raw) &&
    "schemaVersion" in raw
  ) {
    const record = raw as Record<string, unknown>;
    if (record.schemaVersion !== 2) {
      throw new Error(
        `Unsupported collection schemaVersion: ${String(record.schemaVersion)}. Expected 2.`,
      );
    }
    return DeepLinkBundleV2Schema.parse(raw);
  }

  if (Array.isArray(raw)) {
    // Try List<DeeplinkWithCollections>
    const withCollections = z.array(LegacyV1CollectionItemSchema).safeParse(raw);
    if (withCollections.success) {
      const grouped = new Map<string, DeepLinkItem[]>();
      for (const entry of withCollections.data) {
        const parsedConfig = parseIntentConfigJson(entry.deeplink.intentConfigJson);
        const item: DeepLinkItem = {
          title: entry.deeplink.title,
          uri: entry.deeplink.link,
          isFavorite: entry.deeplink.isFavorite ?? false,
          ...(parsedConfig ? { intentConfig: parsedConfig } : {}),
        };
        if (entry.collections.length === 0) {
          const list = grouped.get("Imported") ?? [];
          list.push(item);
          grouped.set("Imported", list);
        } else {
          for (const col of entry.collections) {
            const list = grouped.get(col.name) ?? [];
            list.push(item);
            grouped.set(col.name, list);
          }
        }
      }
      return {
        schemaVersion: 2,
        exportedAt: new Date().toISOString(),
        environments: [],
        collections: Array.from(grouped.entries()).map(([name, items]) => ({
          name,
          items,
        })),
      };
    }

    // Try List<Deeplink>
    const flatLinks = z.array(LegacyV1DeeplinkSchema).safeParse(raw);
    if (flatLinks.success) {
      return {
        schemaVersion: 2,
        exportedAt: new Date().toISOString(),
        environments: [],
        collections: [
          {
            name: "Imported",
            items: flatLinks.data.map((d) => {
              const parsedConfig = parseIntentConfigJson(d.intentConfigJson);
              return {
                title: d.title,
                uri: d.link,
                isFavorite: d.isFavorite ?? false,
                ...(parsedConfig ? { intentConfig: parsedConfig } : {}),
              };
            }),
          },
        ],
      };
    }
  }

  throw new Error(
    "Invalid collection JSON: expected schemaVersion 2 bundle or legacy v1 array.",
  );
}

function parseIntentConfigJson(json?: string | null) {
  if (!json) return undefined;
  try {
    const parsed = JSON.parse(json);
    const validated = IntentConfigSchema.partial().safeParse(parsed);
    return validated.success ? validated.data : undefined;
  } catch {
    return undefined;
  }
}
