import { defineManifest } from '@crxjs/vite-plugin';
import pkg from './package.json' with { type: 'json' };

interface ManifestOptions {
  /** Origin of VITE_API_BASE_URL, e.g. https://api.billtosheet.app */
  apiOrigin: string;
  /** Vite dev server (HMR) needs its own CSP; crxjs handles it in serve mode. */
  isDevServer: boolean;
}

/**
 * Strict MV3 manifest.
 *
 * Least privilege:
 *  - storage        anonymous install id, quota snapshot, dev plan toggle (chrome.storage.local)
 *  - clipboardWrite one-click "Copy text"
 *  - activeTab      reserved for capturing/cropping the current tab on user gesture; grants nothing until clicked
 *
 * No host_permissions: the service worker calls the API with normal CORS, and the
 * backend allow-lists this extension's chrome-extension://<id> origin.
 * The production CSP limits network access (connect-src) to the API origin only.
 */
export function createManifest({ apiOrigin, isDevServer }: ManifestOptions) {
  return defineManifest({
    manifest_version: 3,
    name: 'BillToSheet',
    short_name: 'BillToSheet',
    version: pkg.version,
    description: 'Paste a receipt or invoice image: get text instantly, or export structured CSV / Excel (Pro).',
    minimum_chrome_version: '116',
    action: {
      default_title: 'BillToSheet: paste a receipt image',
      default_popup: 'src/popup/index.html',
    },
    background: {
      service_worker: 'src/background/service-worker.ts',
      type: 'module',
    },
    permissions: ['storage', 'clipboardWrite', 'activeTab'],
    ...(isDevServer
      ? {}
      : {
          content_security_policy: {
            extension_pages: `script-src 'self'; object-src 'self'; connect-src 'self' ${apiOrigin}; img-src 'self' data: blob:; base-uri 'none'`,
          },
        }),
  });
}
