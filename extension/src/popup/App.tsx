import { useCallback, useEffect, useRef, useState } from 'react';
import {
  MAX_IMAGE_BYTES,
  isAllowedImageMime,
  sendMessage,
  type ApiErrorInfo,
  type ExportedFile,
  type ExtractJsonResult,
  type ImagePayload,
  type Plan,
  type StatusPayload,
} from '../shared/messages';
import { blobToBase64, base64ToBytes } from '../shared/encoding';
import { localCsv, localXlsx } from '../shared/localExport';

interface PastedImage extends ImagePayload {
  previewUrl: string;
  size: number;
}

type Busy = null | 'extract' | 'csv' | 'xlsx';

function formatBytes(n: number): string {
  return n < 1024 * 1024 ? `${(n / 1024).toFixed(0)} KB` : `${(n / 1024 / 1024).toFixed(1)} MB`;
}

function downloadFile(file: ExportedFile): void {
  const blob = new Blob([base64ToBytes(file.base64)], { type: file.mimeType });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = file.fileName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export default function App() {
  const [status, setStatus] = useState<StatusPayload | null>(null);
  const [image, setImage] = useState<PastedImage | null>(null);
  const [result, setResult] = useState<ExtractJsonResult | null>(null);
  const [busy, setBusy] = useState<Busy>(null);
  const [error, setError] = useState<ApiErrorInfo | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const previewUrlRef = useRef<string | null>(null);

  // ---- status / quota ---------------------------------------------------
  useEffect(() => {
    void sendMessage({ type: 'GET_STATUS' }).then((r) => r.ok && setStatus(r.data));
    void sendMessage({ type: 'REFRESH_QUOTA' }).then((r) => r.ok && setStatus(r.data));

    // Quota/plan are written to chrome.storage.local by the service worker.
    const onChanged = (changes: Record<string, chrome.storage.StorageChange>, area: string) => {
      if (area === 'local' && (changes.quota || changes.serverPlan)) {
        void sendMessage({ type: 'GET_STATUS' }).then((r) => r.ok && setStatus(r.data));
      }
    };
    chrome.storage.onChanged.addListener(onChanged);
    return () => chrome.storage.onChanged.removeListener(onChanged);
  }, []);

  useEffect(() => () => {
    if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
  }, []);

  const plan: Plan = status?.plan ?? 'free';
  const isPro = plan === 'pro';

  // ---- extraction -------------------------------------------------------
  const runExtract = useCallback(async (img: PastedImage) => {
    setBusy('extract');
    setError(null);
    setNotice(null);
    setResult(null);
    const { previewUrl: _p, size: _s, ...payload } = img;
    const res = await sendMessage({ type: 'EXTRACT_JSON', payload });
    if (res.ok) setResult(res.data);
    else setError(res.error);
    setBusy(null);
  }, []);

  const acceptFile = useCallback(
    async (file: File) => {
      setError(null);
      setNotice(null);
      if (!isAllowedImageMime(file.type)) {
        setError({ code: 'UNSUPPORTED_MEDIA_TYPE', message: `ไม่รองรับไฟล์ประเภท ${file.type || 'unknown'} (ใช้ PNG, JPEG, WebP หรือ GIF)` });
        return;
      }
      if (file.size > MAX_IMAGE_BYTES) {
        setError({ code: 'FILE_TOO_LARGE', message: `รูปใหญ่เกินไป (${formatBytes(file.size)}) จำกัด 8 MB` });
        return;
      }
      if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
      const previewUrl = URL.createObjectURL(file);
      previewUrlRef.current = previewUrl;
      const ext = file.type.split('/')[1] ?? 'png';
      const img: PastedImage = {
        imageBase64: await blobToBase64(file),
        mimeType: file.type,
        fileName: file.name && file.name !== 'image.png' ? file.name : `pasted-${Date.now()}.${ext}`,
        previewUrl,
        size: file.size,
      };
      setImage(img);
      await runExtract(img);
    },
    [runExtract],
  );

  // ---- paste (Ctrl+V / Cmd+V) and drag & drop ---------------------------
  useEffect(() => {
    const onPaste = (e: ClipboardEvent) => {
      const items = Array.from(e.clipboardData?.items ?? []);
      const file = items.find((i) => i.kind === 'file' && i.type.startsWith('image/'))?.getAsFile();
      if (file) {
        e.preventDefault();
        void acceptFile(file);
      } else if (items.length > 0) {
        setNotice('คลิปบอร์ดไม่มีรูปภาพ ลองครอปหน้าจอ (Win+Shift+S / Cmd+Ctrl+Shift+4) แล้ววางใหม่');
      }
    };
    const onDragOver = (e: DragEvent) => e.preventDefault();
    const onDrop = (e: DragEvent) => {
      e.preventDefault();
      const file = e.dataTransfer?.files?.[0];
      if (file) void acceptFile(file);
    };
    window.addEventListener('paste', onPaste);
    window.addEventListener('dragover', onDragOver);
    window.addEventListener('drop', onDrop);
    return () => {
      window.removeEventListener('paste', onPaste);
      window.removeEventListener('dragover', onDragOver);
      window.removeEventListener('drop', onDrop);
    };
  }, [acceptFile]);

  // ---- actions ----------------------------------------------------------
  const copyText = async () => {
    if (!result?.rawText) return;
    try {
      await navigator.clipboard.writeText(result.rawText);
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    } catch (err) {
      setError({ code: 'CLIPBOARD_ERROR', message: err instanceof Error ? err.message : 'Copy failed' });
    }
  };

  const exportAs = async (format: 'csv' | 'xlsx') => {
    if (!image) return;
    setBusy(format);
    setError(null);
    setNotice(null);
    const { previewUrl: _p, size: _s, ...payload } = image;
    // The backend caches OCR by SHA-256 of the image, so this does not re-run OCR.
    const res = await sendMessage({ type: 'EXPORT_FILE', payload: { ...payload, format } });
    if (res.ok) {
      downloadFile(res.data);
    } else if ((res.error.code === 'NETWORK_ERROR' || res.error.code === 'TIMEOUT') && result?.data) {
      // Offline fallback from the last structured result.
      const file = format === 'csv' ? localCsv(result.data) : await localXlsx(result.data, result.warnings);
      downloadFile(file);
      setNotice('เซิร์ฟเวอร์ไม่ตอบสนอง จึงสร้างไฟล์จากผลลัพธ์ล่าสุดในเครื่องแทน');
    } else {
      setError(res.error);
    }
    setBusy(null);
  };

  const changeDevPlan = async (next: Plan) => {
    const res = await sendMessage({ type: 'SET_DEV_PLAN', payload: { plan: next } });
    if (res.ok) setStatus(res.data);
    if (image) await runExtract(image);
  };

  const clearAll = () => {
    setImage(null);
    setResult(null);
    setError(null);
    setNotice(null);
  };

  // ---- render -----------------------------------------------------------
  const quota = status?.quota;
  const quotaLabel = isPro ? 'Pro: ไม่จำกัด' : quota && quota.limit !== null ? `Free: เหลือ ${quota.remaining ?? '?'}/${quota.limit} รูปวันนี้` : 'Free';

  return (
    <main className="app">
      <header className="header">
        <h1>BillToSheet</h1>
        <span className={`badge ${isPro ? 'badge-pro' : ''}`} title={status ? `Install ID: ${status.installId}` : ''}>
          {quotaLabel}
        </span>
      </header>

      {!image ? (
        <section className="dropzone" tabIndex={0} aria-label="Paste area">
          <p className="dropzone-title">วางรูปใบเสร็จ / ใบกำกับภาษี</p>
          <p className="muted">
            กด <kbd>Ctrl</kbd>+<kbd>V</kbd> (Mac: <kbd>⌘</kbd>+<kbd>V</kbd>) หรือลากไฟล์มาวาง
          </p>
          <p className="muted small">PNG, JPEG, WebP, GIF · สูงสุด 8 MB</p>
        </section>
      ) : (
        <section className="preview">
          <img src={image.previewUrl} alt="Pasted receipt preview" />
          <div className="preview-meta">
            <span className="muted small">
              {image.fileName} · {formatBytes(image.size)}
            </span>
            <button type="button" className="link" onClick={clearAll} disabled={busy !== null}>
              ล้าง
            </button>
          </div>
        </section>
      )}

      {busy === 'extract' && (
        <div className="loading" role="status">
          <span className="spinner" aria-hidden="true" /> กำลังอ่านข้อความ…
        </div>
      )}

      {error && (
        <div className="alert alert-error" role="alert">
          <strong>{error.code}</strong>: {error.message}
          {error.code === 'PLAN_REQUIRED' && <div className="small">อัปเกรดเป็น Pro เพื่อ Export CSV / Excel</div>}
        </div>
      )}
      {notice && <div className="alert alert-info">{notice}</div>}

      {result && (
        <>
          {result.warnings.length > 0 && (
            <section className="warnings">
              <h2>ข้อควรตรวจสอบ ({result.warnings.length})</h2>
              <ul>
                {result.warnings.map((w, i) => (
                  <li key={`${w.code}-${i}`}>
                    <code>{w.code}</code> {w.message}
                  </li>
                ))}
              </ul>
            </section>
          )}

          <section className="output">
            <div className="output-head">
              <h2>
                ข้อความ {result.cached && <span className="muted small">(cache)</span>}
              </h2>
              <button type="button" onClick={copyText} disabled={!result.rawText}>
                {copied ? 'คัดลอกแล้ว ✓' : 'คัดลอก'}
              </button>
            </div>
            <textarea readOnly value={result.rawText} rows={8} spellCheck={false} />
          </section>

          {result.data && (
            <p className="muted small">
              {result.data.vendor.name ?? '-'} · {result.data.document.receipt_no ?? '-'} · {result.data.items.length} รายการ · รวม{' '}
              {result.data.summary.grand_total.toLocaleString('th-TH', { minimumFractionDigits: 2 })} {result.data.document.currency}
            </p>
          )}

          <div className="actions">
            <button type="button" onClick={() => void exportAs('csv')} disabled={!isPro || busy !== null} title={isPro ? 'CSV (UTF-8 BOM, เปิดใน Excel ภาษาไทยได้)' : 'Pro only'}>
              {busy === 'csv' ? 'กำลังสร้าง…' : 'Export CSV'}
            </button>
            <button type="button" onClick={() => void exportAs('xlsx')} disabled={!isPro || busy !== null} title={isPro ? 'Excel (.xlsx)' : 'Pro only'}>
              {busy === 'xlsx' ? 'กำลังสร้าง…' : 'Export XLSX'}
            </button>
          </div>
          {!isPro && <p className="muted small center">Export CSV / XLSX และการตรวจยอดรวมใช้ได้ในแผน Pro</p>}
        </>
      )}

      <footer className="footer">
        <label className="small" title="MVP only: sends the x-plan header. The backend ignores it unless ALLOW_PLAN_HEADER=true.">
          แผน (dev only):{' '}
          <select value={plan} onChange={(e) => void changeDevPlan(e.target.value as Plan)} disabled={busy !== null}>
            <option value="free">Free</option>
            <option value="pro">Pro</option>
          </select>
        </label>
        <span className="muted small" title={status?.apiBaseUrl}>
          API: {status ? new URL(status.apiBaseUrl).host : '…'}
        </span>
      </footer>
    </main>
  );
}
