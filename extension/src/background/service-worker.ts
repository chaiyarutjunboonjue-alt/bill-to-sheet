/// <reference types="chrome-types" />
import {
  isRequestMessage,
  type ApiErrorInfo,
  type ExportedFile,
  type ExtractJsonResult,
  type ImagePayload,
  type MessageType,
  type Plan,
  type QuotaSnapshot,
  type RequestMessage,
  type ResponseMap,
  type Result,
  type StatusPayload,
} from '../shared/messages';
import { API_BASE_URL, REQUEST_TIMEOUT_MS } from '../shared/config';
import { base64ToBytes, bytesToBase64 } from '../shared/encoding';
import { ensureInstallId, getItem, setItems } from '../shared/storage';

/**
 * MV3 background service worker.
 * - Stateless: every value is read from chrome.storage.local per request,
 *   because Chrome can terminate the worker at any time.
 * - Only this extension's own pages may talk to it (sender.id check).
 */

class ApiError extends Error {
  constructor(public readonly info: ApiErrorInfo) {
    super(info.message);
  }
}

chrome.runtime.onInstalled.addListener(() => {
  void ensureInstallId();
});

// ---------------------------------------------------------------------------
// Status / quota
// ---------------------------------------------------------------------------

async function getStatus(): Promise<StatusPayload> {
  const [installId, devPlan, serverPlan, quota] = await Promise.all([ensureInstallId(), getItem('devPlan'), getItem('serverPlan'), getItem('quota')]);
  return { installId, plan: serverPlan ?? devPlan ?? 'free', quota: quota ?? null, apiBaseUrl: API_BASE_URL };
}

function parseQuotaHeaders(headers: Headers): QuotaSnapshot | null {
  const limit = headers.get('X-Quota-Limit');
  const remaining = headers.get('X-Quota-Remaining');
  if (limit === null && remaining === null) return null;
  const toNum = (v: string | null) => (v === null || v === 'unlimited' ? null : Number.parseInt(v, 10));
  return { limit: toNum(limit), remaining: toNum(remaining), resetAt: headers.get('X-Quota-Reset'), updatedAt: new Date().toISOString() };
}

/** Persist plan/quota from any API response so the popup can display it. */
async function recordServerState(headers: Headers): Promise<void> {
  const quota = parseQuotaHeaders(headers);
  const plan = headers.get('X-Plan');
  const update: Parameters<typeof setItems>[0] = {};
  if (quota) update.quota = quota;
  if (plan === 'free' || plan === 'pro') update.serverPlan = plan;
  if (Object.keys(update).length) await setItems(update);
}

// ---------------------------------------------------------------------------
// HTTP
// ---------------------------------------------------------------------------

async function apiFetch(path: string, init: RequestInit = {}): Promise<Response> {
  const [installId, devPlan] = await Promise.all([ensureInstallId(), getItem('devPlan')]);
  const headers = new Headers(init.headers);
  headers.set('x-install-id', installId);
  // MVP PLACEHOLDER: the backend only honours x-plan when ALLOW_PLAN_HEADER=true.
  // TODO(auth): send `Authorization: Bearer <license JWT>` instead.
  if (devPlan) headers.set('x-plan', devPlan);

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  let res: Response;
  try {
    res = await fetch(`${API_BASE_URL}${path}`, { ...init, headers, signal: controller.signal });
  } catch (err) {
    const aborted = err instanceof DOMException && err.name === 'AbortError';
    throw new ApiError({
      code: aborted ? 'TIMEOUT' : 'NETWORK_ERROR',
      message: aborted ? 'The server took too long to respond' : `Cannot reach ${API_BASE_URL}. Is the backend running?`,
    });
  } finally {
    clearTimeout(timer);
  }

  await recordServerState(res.headers);

  if (!res.ok) {
    let info: ApiErrorInfo = { code: `HTTP_${res.status}`, message: res.statusText || 'Request failed', status: res.status };
    try {
      const body = (await res.json()) as { error?: { code?: string; message?: string } };
      if (body.error?.code) info = { code: body.error.code, message: body.error.message ?? info.message, status: res.status };
    } catch {
      /* non-JSON error body */
    }
    throw new ApiError(info);
  }
  return res;
}

function buildForm({ imageBase64, mimeType, fileName }: ImagePayload): FormData {
  const form = new FormData();
  form.append('image', new Blob([base64ToBytes(imageBase64)], { type: mimeType }), fileName);
  return form;
}

function fileNameFromDisposition(header: string | null, fallback: string): string {
  if (!header) return fallback;
  const star = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (star?.[1]) return decodeURIComponent(star[1]);
  const plain = /filename="?([^";]+)"?/i.exec(header);
  return plain?.[1] ?? fallback;
}

async function extractJson(payload: ImagePayload): Promise<ExtractJsonResult> {
  const res = await apiFetch('/api/extract?format=json', { method: 'POST', body: buildForm(payload) });
  return (await res.json()) as ExtractJsonResult;
}

async function exportFile(payload: ImagePayload & { format: 'csv' | 'xlsx' }): Promise<ExportedFile> {
  const res = await apiFetch(`/api/extract?format=${payload.format}`, { method: 'POST', body: buildForm(payload) });
  const bytes = new Uint8Array(await res.arrayBuffer());
  return {
    fileName: fileNameFromDisposition(res.headers.get('Content-Disposition'), `receipt.${payload.format}`),
    mimeType: res.headers.get('Content-Type') ?? 'application/octet-stream',
    base64: bytesToBase64(bytes),
  };
}

async function refreshQuota(): Promise<StatusPayload> {
  await apiFetch('/api/me');
  return getStatus();
}

// ---------------------------------------------------------------------------
// Message router
// ---------------------------------------------------------------------------

type Handlers = { [K in MessageType]: (msg: Extract<RequestMessage, { type: K }>) => Promise<ResponseMap[K]> };

const handlers: Handlers = {
  GET_STATUS: () => getStatus(),
  REFRESH_QUOTA: () => refreshQuota(),
  SET_DEV_PLAN: async ({ payload }) => {
    const plan: Plan = payload.plan === 'pro' ? 'pro' : 'free';
    await setItems({ devPlan: plan, serverPlan: plan });
    return refreshQuota().catch(() => getStatus());
  },
  EXTRACT_JSON: ({ payload }) => extractJson(payload),
  EXPORT_FILE: ({ payload }) => exportFile(payload),
};

async function dispatch(message: RequestMessage): Promise<Result<unknown>> {
  try {
    const handler = handlers[message.type] as (m: RequestMessage) => Promise<unknown>;
    return { ok: true, data: await handler(message) };
  } catch (err) {
    if (err instanceof ApiError) return { ok: false, error: err.info };
    console.error('[billtosheet] unexpected error', err);
    return { ok: false, error: { code: 'INTERNAL', message: err instanceof Error ? err.message : String(err) } };
  }
}

chrome.runtime.onMessage.addListener((message: unknown, sender, sendResponse) => {
  // Reject messages from other extensions or web pages.
  if (sender.id !== chrome.runtime.id || !isRequestMessage(message)) return false;
  void dispatch(message).then(sendResponse);
  return true; // keep the channel open for the async response
});
