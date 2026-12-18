# BillToSheet

Chrome Extension (Manifest V3) + Backend API that turns a pasted or cropped image of a receipt or invoice into:

| Plan | What you get |
| ---- | ------------ |
| **Free** | Raw text (OCR), one-click copy. Daily quota per anonymous install. |
| **Pro** | Structured JSON for Thai receipts / tax invoices, validation warnings, **CSV** (UTF-8 BOM for Thai Excel) and **Excel (.xlsx)** export. |

The OCR engine is a pluggable adapter. A **mock provider is on by default**, so everything runs locally with no API keys.

```
BillToSheet/
├── backend/                 Java 21 + Spring Boot 4 (Spring MVC, multipart) + Apache POI, Maven
│   ├── pom.xml, mvnw, mvnw.cmd
│   └── src/main/java/com/billtosheet/
│       ├── BillToSheetApplication.java
│       ├── config/AppProperties.java     billtosheet.* settings (application.yml / env vars)
│       ├── config/WebConfig.java         CORS for chrome-extension:// origins
│       ├── web/ExtractController.java    POST /api/extract, GET /api/me, GET /health
│       ├── web/ApiExceptionHandler.java  JSON errors
│       ├── web/ImageSniffer.java         image mime + magic-byte check
│       ├── plan/PlanResolver.java        server-side plan gating (x-plan = MVP placeholder)
│       ├── cache/                        SHA-256 OcrCache interface + in-memory LRU/TTL + in-flight dedupe
│       ├── quota/                        free-tier daily QuotaStore (pluggable)
│       ├── ocr/VisionOcrService.java     runVisionOcr(buffer, mimeType) + provider registry
│       ├── ocr/ReceiptData.java          typed Thai receipt schema (records)
│       ├── ocr/ReceiptNormalizer.java    loose provider JSON -> ReceiptData
│       ├── ocr/MockOcrProvider.java      mock provider
│       ├── ocr/OllamaOcrProvider.java    local vision model via Ollama
│       ├── validation/ReceiptValidator.java
│       └── export/                       CsvExporter, XlsxExporter, ItemColumns
│   ├── src/main/resources/application.yml
│   ├── src/main/resources/schema/thai-receipt.schema.json   JSON Schema for a Vision LLM
│   └── src/test/java/...                 JUnit 5 unit + HTTP integration tests
├── extension/               React + Vite + TypeScript + @crxjs/vite-plugin + chrome-types + xlsx
│   ├── manifest.ts          strict MV3 manifest (storage, clipboardWrite, activeTab)
│   ├── vite.config.ts
│   ├── .env.example         VITE_API_BASE_URL (default http://localhost:8787 when unset)
│   └── src/
│       ├── popup/App.tsx            paste UI
│       ├── background/service-worker.ts
│       └── shared/                  messages.ts (typed contracts), storage.ts, csv.ts, localExport.ts, ...
└── README.md
```

## Requirements

- **JDK 21+** for the backend (Maven is not required; the included `mvnw` wrapper downloads it)
- Node.js **20+** and npm for building the extension
- Google Chrome 116+

## 1. Run the backend

```bash
cd backend
./mvnw spring-boot:run          # Windows: mvnw.cmd spring-boot:run
```

Or build a jar and run it:

```bash
./mvnw clean package            # Windows: mvnw.cmd clean package
java -jar target/billtosheet-backend-0.1.0.jar
```

The API listens on `http://localhost:8787`. Check it with:

```bash
curl http://localhost:8787/health
```

Run the tests:

```bash
./mvnw test                     # Windows: mvnw.cmd test
```

You can also open `backend/` in IntelliJ IDEA as a Maven project and run `BillToSheetApplication`.

### API

`POST /api/extract?format=json|csv|xlsx` (default `json`), `multipart/form-data` with field **`image`** (PNG, JPEG, WebP or GIF, max 8 MB).

Headers:

| Header | Purpose |
| ------ | ------- |
| `x-install-id` | Anonymous install id from the extension (free-tier quota). |
| `x-plan: pro` | **MVP placeholder only.** Honoured only when `ALLOW_PLAN_HEADER=true`. See "Plan gating" below. |

```bash
# Free: raw text only
curl -F "image=@receipt.jpg" "http://localhost:8787/api/extract"

# Pro (dev placeholder): structured JSON + warnings
curl -H "x-plan: pro" -F "image=@receipt.jpg" "http://localhost:8787/api/extract?format=json"

# Pro: CSV and Excel. Same image, so OCR is served from cache (X-Cache: HIT)
curl -H "x-plan: pro" -F "image=@receipt.jpg" -OJ "http://localhost:8787/api/extract?format=csv"
curl -H "x-plan: pro" -F "image=@receipt.jpg" -OJ "http://localhost:8787/api/extract?format=xlsx"
```

`GET /api/me` returns the caller's plan and remaining quota without consuming it.

Errors are always JSON: `{ "ok": false, "error": { "code": "...", "message": "..." } }`
(`400 IMAGE_REQUIRED / INVALID_FORMAT`, `403 PLAN_REQUIRED`, `413 FILE_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE`, `429 QUOTA_EXCEEDED`, `502 OCR_FAILED`).

Response headers: `X-Plan`, `X-Cache` (`HIT`/`MISS`), `X-Quota-Limit`, `X-Quota-Remaining`, `X-Quota-Reset`.

### Backend settings

Settings live in `backend/src/main/resources/application.yml` under `billtosheet.*`. Each one can be overridden with an environment variable (or `--billtosheet.xxx=` on the command line).

| Env variable | Default | Notes |
| ------------ | ------- | ----- |
| `PORT` | `8787` | |
| `CORS_ORIGINS` | *(empty)* | Comma-separated. **Set to `chrome-extension://<your-extension-id>` in production.** Empty (outside the `prod` profile) allows any `chrome-extension://` origin and localhost. |
| `OCR_PROVIDER` | `mock` | `mock` or `ollama` (see "Local OCR with Ollama"). Unknown values fall back to `mock`. |
| `MOCK_SCENARIO` | `ok` | `ok`, `mismatch` (sub_total warning) or `multipage` ("1 of 2" warning). |
| `CACHE_TTL_SECONDS` | `3600` | OCR cache lifetime. |
| `CACHE_MAX_ENTRIES` | `500` | LRU size. |
| `FREE_DAILY_QUOTA` | `20` | Images per install id per UTC day. Cache hits are free. |
| `ALLOW_PLAN_HEADER` | `true` | **Forced to `false` by the `prod` profile** (`SPRING_PROFILES_ACTIVE=prod`). |

Upload limits (8 MB per image) are set by `spring.servlet.multipart.*` in the same file.

Windows PowerShell example:

```powershell
$env:MOCK_SCENARIO="mismatch"; .\mvnw.cmd spring-boot:run
```

## 2. Build and load the extension

```bash
cd extension
npm install
npm run build               # type-checks, then writes extension/dist
```

The API URL comes from `VITE_API_BASE_URL` (default `http://localhost:8787` when no env file sets it). To point at another server, create `extension/.env.local` (dev) or `extension/.env.production.local` (release) with:

```
VITE_API_BASE_URL=https://api.example.com
```

Production builds require `https://` (localhost is allowed for testing). The URL is also written into the manifest's CSP `connect-src`, so the extension can talk to that origin only.

### Load unpacked in Chrome

1. Open `chrome://extensions`.
2. Turn on **Developer mode** (top right).
3. Click **Load unpacked** and select the **`extension/dist`** folder.
4. Pin **BillToSheet** from the puzzle-piece menu.
5. Copy the extension **ID** shown on the card. For production, put it in the backend's `CORS_ORIGINS` as `chrome-extension://<ID>`.

After each `npm run build`, click the reload icon on the extension card.

For live development with HMR, run `npm run dev` and load the same `extension/dist` folder; @crxjs keeps it in sync.

## 3. Use it

1. Take a screenshot or crop of a receipt: **Win+Shift+S** (Windows) or **Cmd+Ctrl+Shift+4** (macOS, copies to clipboard).
2. Click the BillToSheet icon and press **Ctrl+V** / **Cmd+V** in the popup (drag and drop also works).
3. The popup shows the preview, a loading state, then the raw text. Click **คัดลอก** to copy it.
4. On Pro you also get the validation warnings list and **Export CSV** / **Export XLSX**.
5. For local testing, switch **แผน (dev only)** in the popup footer to **Pro**. This sends the `x-plan` header, which the backend accepts only while `ALLOW_PLAN_HEADER=true`.

If the backend is unreachable during an export, the popup builds the CSV/XLSX locally from the last Pro JSON result (SheetJS, loaded on demand).

## How it works

### Plan gating (read before production)

The plan is resolved **on the server** in `backend/src/main/java/com/billtosheet/plan/PlanResolver.java`. The `x-plan` header is a clearly marked **MVP placeholder**: anyone can send it. Before launch:

- Run with `SPRING_PROFILES_ACTIVE=prod`, which forces `allow-plan-header` off.
- Implement the `TODO(auth)` block: verify a license key or a signed JWT (`Authorization: Bearer ...`), for example with `spring-boot-starter-oauth2-resource-server` and your provider's JWKS, then look up the subscription server-side.
- Never trust client-supplied plan flags.

### OCR cache

`POST /api/extract` hashes the image with SHA-256 and caches the OCR result under `ocr:<provider>:<sha256>`. Exporting the same image as JSON, then CSV, then XLSX runs OCR once (see the `X-Cache` header). Concurrent requests for the same image share one OCR call. `OcrCache` is an interface (`get`/`put`/`size`); register a Redis- or Caffeine-backed bean in place of `InMemoryOcrCache` to share the cache across instances. `QuotaStore` works the same way.

### Plugging in a real OCR / Vision LLM

`VisionOcrService.runVisionOcr(buffer, mimeType)` calls the active `OcrProvider` bean:

```java
@Component
public class MyVisionProvider implements OcrProvider {
    public String name() { return "my-provider"; }
    public Extraction extract(byte[] image, String mimeType) throws Exception {
        // call your Vision LLM / Document AI SDK here
        Map<String, Object> json = ...;            // model output parsed as a Map
        return new Extraction(rawText, ReceiptNormalizer.fromMap(json));
    }
}
```

1. Add the class under `com.billtosheet.ocr` (any `@Component` implementing `OcrProvider` is registered by name).
2. Give the model `src/main/resources/schema/thai-receipt.schema.json` as its structured-output schema.
3. Set `OCR_PROVIDER=my-provider`.

`ReceiptNormalizer` turns loose output such as `"1,234.50"` into `1234.5` and fills missing parts, so the typed schema (`vendor`, `document`, `customer`, `items`, `summary`, `page`) always holds. Convert Buddhist Era years (e.g. 2569) to Gregorian `yyyy-MM-dd` in the provider.

### Local OCR with Ollama (data stays on your machine)

`OCR_PROVIDER=ollama` sends the image to a vision model running locally in [Ollama](https://ollama.com). Nothing leaves your computer. The model gets the receipt JSON Schema through Ollama structured outputs, so it answers with JSON matching `vendor`, `document`, `customer`, `items`, `summary`, `page` plus `raw_text`.

**Model size.** Pick by free GPU memory (VRAM):

| Model | Download | Fits |
| ----- | -------- | ---- |
| `qwen3-vl:4b` (default) | 3.3 GB | 6 GB GPUs such as a GTX 1660. Close heavy apps (IntelliJ, many Chrome tabs) while it runs. |
| `qwen3-vl:8b` | 6.1 GB | 8 GB+ free VRAM. More accurate on dense Thai text. |
| `qwen3-vl:2b` | 1.9 GB | Very low memory; noticeably less accurate. |

Setup on Windows (Ollama 0.12.7+):

```powershell
# 1. Install Ollama
winget install Ollama.Ollama

# 2. Optional: keep models on D: (C: has less space). Set once, then restart Ollama.
setx OLLAMA_MODELS "D:\ollama\models"

# 3. Download the model
ollama pull qwen3-vl:4b

# 4. Run the backend with the local provider
cd D:\PROJECT\BillToSheet\backend
$env:OCR_PROVIDER="ollama"; .\mvnw.cmd spring-boot:run
```

| Env variable | Default | Notes |
| ------------ | ------- | ----- |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | |
| `OLLAMA_MODEL` | `qwen3-vl:4b` | Part of the cache key, so switching models never serves stale results. |
| `OLLAMA_TIMEOUT_SECONDS` | `180` | The extension waits up to 180 s too. Keep the popup open while it reads. |
| `OLLAMA_KEEP_ALIVE` | `10m` | How long the model stays loaded after a request. |

The first request after start-up is slow while the model loads into memory. If Ollama is not running, the API answers `502 OCR_FAILED` and the backend log says `Cannot reach Ollama`.

### Validation (`validateReceipt`)

| Code | Rule |
| ---- | ---- |
| `SUBTOTAL_MISMATCH` | `sum(items[].pre_tax_amount)` differs from `summary.sub_total` by more than 0.01 THB. |
| `MULTI_PAGE` | `page.total > 1`, or the page label / raw text contains e.g. `1 of 2`, `หน้า 1/2`, `Page 2 of 3`. |
| `NO_ITEMS` | No line items detected. |

### Export formats

- **CSV**: UTF-8 with BOM (`\uFEFF`) so Thai opens correctly in Excel, CRLF line endings, RFC 4180 quoting (fields with `,` `"` CR/LF are quoted, quotes doubled). One row per item, flattened with `receipt_no` and `issue_date` (plus vendor name and tax id). Text cells starting with `= + - @` are prefixed with `'` to block spreadsheet formula injection.
- **XLSX**: `Items` sheet with numeric columns (stored as numbers, `#,##0.00` format, totals row with `SUM` formulas) and a `Summary` sheet (document, vendor, customer, totals, page, warnings).

### Extension design

- `src/shared/messages.ts` defines every popup to service-worker message and its response type; the worker's handler table is checked against it at compile time.
- `src/background/service-worker.ts` keeps no in-memory state. The anonymous install id (`crypto.randomUUID()`), plan and quota snapshot live in `chrome.storage.local`, because Chrome can stop the worker at any time. It accepts messages only from its own extension.
- Permissions are only `storage`, `clipboardWrite` and `activeTab`. There are no `host_permissions`: the worker calls the API with normal CORS, and the backend allow-lists the extension origin.

### Note on the `xlsx` package

The npm registry's `xlsx` stops at 0.18.5. The extension only *writes* workbooks (offline fallback), which avoids the known issues in that version's file *parsing*. If you want the current SheetJS build, install it from the SheetJS CDN: `npm i https://cdn.sheetjs.com/xlsx-0.20.3/xlsx-0.20.3.tgz`.
