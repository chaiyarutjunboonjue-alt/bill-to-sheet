/**
 * Type-safe message contracts between the popup and the background service worker.
 * Every request has exactly one response type (see ResponseMap), enforced at compile time.
 */

export type Plan = 'free' | 'pro';
export type ExportFormat = 'json' | 'csv' | 'xlsx';

export const ALLOWED_IMAGE_MIME_TYPES = ['image/png', 'image/jpeg', 'image/webp', 'image/gif'] as const;
export type AllowedImageMimeType = (typeof ALLOWED_IMAGE_MIME_TYPES)[number];
export const MAX_IMAGE_BYTES = 8 * 1024 * 1024;

export function isAllowedImageMime(mime: string): mime is AllowedImageMimeType {
  return (ALLOWED_IMAGE_MIME_TYPES as readonly string[]).includes(mime);
}

// ---------------------------------------------------------------------------
// Domain types (mirror backend ReceiptData.java / thai-receipt.schema.json)
// ---------------------------------------------------------------------------

export interface Party {
  name: string | null;
  tax_id: string | null;
  branch: string | null;
  address: string | null;
  phone?: string | null;
}

export interface LineItem {
  line_no: number;
  description: string;
  quantity: number;
  unit: string | null;
  unit_price: number;
  discount: number;
  pre_tax_amount: number;
  vat_rate: number;
  vat_amount: number;
  total_amount: number;
}

export interface ReceiptData {
  vendor: Party;
  document: {
    type: 'receipt' | 'tax_invoice' | 'receipt_tax_invoice' | 'invoice' | 'abbreviated_tax_invoice' | 'unknown';
    receipt_no: string | null;
    issue_date: string | null;
    currency: string;
    reference_no: string | null;
  };
  customer: Party;
  items: LineItem[];
  summary: {
    sub_total: number;
    discount_total: number;
    vat_rate: number;
    vat_amount: number;
    grand_total: number;
    withholding_tax: number | null;
    amount_in_words: string | null;
  };
  page: { current: number; total: number; label: string | null };
}

export interface ValidationWarning {
  code: 'SUBTOTAL_MISMATCH' | 'MULTI_PAGE' | 'NO_ITEMS' | (string & {});
  severity: 'warning' | 'info';
  message: string;
  details?: Record<string, unknown>;
}

export interface QuotaSnapshot {
  /** null = unlimited (Pro) or unknown yet */
  limit: number | null;
  remaining: number | null;
  resetAt: string | null;
  updatedAt: string;
}

/** Body of POST /api/extract?format=json */
export interface ExtractJsonResult {
  ok: true;
  plan: Plan;
  cached: boolean;
  provider: string;
  sha256: string;
  rawText: string;
  warnings: ValidationWarning[];
  /** Pro only */
  data?: ReceiptData;
}

export interface ExportedFile {
  fileName: string;
  mimeType: string;
  base64: string;
}

export interface StatusPayload {
  installId: string;
  plan: Plan;
  quota: QuotaSnapshot | null;
  apiBaseUrl: string;
}

export interface ImagePayload {
  /** Raw base64 (no data: prefix). Messages are JSON-serialised, so Blobs cannot be sent. */
  imageBase64: string;
  mimeType: AllowedImageMimeType;
  fileName: string;
}

// ---------------------------------------------------------------------------
// Requests / responses
// ---------------------------------------------------------------------------

export type RequestMessage =
  | { type: 'GET_STATUS' }
  | { type: 'REFRESH_QUOTA' }
  | { type: 'SET_DEV_PLAN'; payload: { plan: Plan } }
  | { type: 'EXTRACT_JSON'; payload: ImagePayload }
  | { type: 'EXPORT_FILE'; payload: ImagePayload & { format: Exclude<ExportFormat, 'json'> } };

export interface ResponseMap {
  GET_STATUS: StatusPayload;
  REFRESH_QUOTA: StatusPayload;
  SET_DEV_PLAN: StatusPayload;
  EXTRACT_JSON: ExtractJsonResult;
  EXPORT_FILE: ExportedFile;
}

export type MessageType = RequestMessage['type'];
export type MessageOf<T extends MessageType> = Extract<RequestMessage, { type: T }>;

export interface ApiErrorInfo {
  code: string;
  message: string;
  status?: number;
}

export type Result<T> = { ok: true; data: T } | { ok: false; error: ApiErrorInfo };

const MESSAGE_TYPES: ReadonlySet<string> = new Set<MessageType>(['GET_STATUS', 'REFRESH_QUOTA', 'SET_DEV_PLAN', 'EXTRACT_JSON', 'EXPORT_FILE']);

/** Runtime guard for messages arriving in the service worker. */
export function isRequestMessage(value: unknown): value is RequestMessage {
  return typeof value === 'object' && value !== null && MESSAGE_TYPES.has((value as { type?: unknown }).type as string);
}

/** Typed wrapper around chrome.runtime.sendMessage. Never rejects; returns a Result. */
export async function sendMessage<T extends MessageType>(message: MessageOf<T>): Promise<Result<ResponseMap[T]>> {
  try {
    const response = (await chrome.runtime.sendMessage(message)) as Result<ResponseMap[T]> | undefined;
    if (!response) {
      return { ok: false, error: { code: 'NO_RESPONSE', message: 'Background service worker did not respond' } };
    }
    return response;
  } catch (err) {
    return { ok: false, error: { code: 'MESSAGING_ERROR', message: err instanceof Error ? err.message : String(err) } };
  }
}
