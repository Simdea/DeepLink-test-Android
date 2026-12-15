import { z } from "zod";

export const ExtraTypeSchema = z.enum([
  "STRING",
  "INT",
  "LONG",
  "BOOLEAN",
  "FLOAT",
  "URI",
]);

export type ExtraType = z.infer<typeof ExtraTypeSchema>;

export const IntentExtraSchema = z.object({
  key: z.string().min(1),
  type: ExtraTypeSchema.default("STRING"),
  value: z.string(),
});

export type IntentExtra = z.infer<typeof IntentExtraSchema>;

export const IntentFlagSchema = z.string();

export const IntentConfigSchema = z.object({
  action: z.string().min(1).default("android.intent.action.VIEW"),
  categories: z.array(z.string()).default([]),
  flags: z.array(IntentFlagSchema).default(["FLAG_ACTIVITY_NEW_TASK"]),
  targetPackage: z.string().nullable().optional(),
  targetComponent: z.string().nullable().optional(),
  mimeType: z.string().nullable().optional(),
  extras: z.array(IntentExtraSchema).default([]),
});

export type IntentConfig = z.infer<typeof IntentConfigSchema>;

export const IntentConfigInputSchema = z.object({
  action: z.string().min(1).optional(),
  categories: z.array(z.string()).optional(),
  flags: z.array(z.string()).optional(),
  targetPackage: z.string().nullable().optional(),
  targetComponent: z.string().nullable().optional(),
  mimeType: z.string().nullable().optional(),
  extras: z.array(IntentExtraSchema).optional(),
});

export type IntentConfigInput = z.infer<typeof IntentConfigInputSchema>;

export function normalizeIntentConfig(
  input?: IntentConfigInput | null,
): IntentConfig {
  return {
    action: input?.action ?? "android.intent.action.VIEW",
    categories: input?.categories ?? [],
    flags: input?.flags ?? ["FLAG_ACTIVITY_NEW_TASK"],
    targetPackage: input?.targetPackage ?? null,
    targetComponent: input?.targetComponent ?? null,
    mimeType: input?.mimeType ?? null,
    extras: input?.extras ?? [],
  };
}
