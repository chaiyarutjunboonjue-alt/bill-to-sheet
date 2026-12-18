import type { Plan, QuotaSnapshot } from './messages';

/**
 * Typed wrapper over chrome.storage.local. MV3 service workers are terminated
 * when idle, so ALL state lives here, never in module-level variables.
 */
export interface StorageSchema {
  installId: string;
  /** MVP dev toggle; sent as x-plan header, which the backend only honours in dev. */
  devPlan: Plan;
  /** Plan last confirmed by the server */
  serverPlan: Plan;
  quota: QuotaSnapshot;
}

export type StorageKey = keyof StorageSchema;

export async function getItem<K extends StorageKey>(key: K): Promise<StorageSchema[K] | undefined> {
  const result = await chrome.storage.local.get(key);
  return result[key] as StorageSchema[K] | undefined;
}

export async function setItems(items: Partial<StorageSchema>): Promise<void> {
  await chrome.storage.local.set(items);
}

/** Anonymous, random install id (no PII). Created once and persisted. */
export async function ensureInstallId(): Promise<string> {
  const existing = await getItem('installId');
  if (existing) return existing;
  const id = crypto.randomUUID();
  await setItems({ installId: id });
  return id;
}
