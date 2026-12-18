import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import { crx } from '@crxjs/vite-plugin';
import { createManifest } from './manifest.ts';

export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const apiBaseUrl = env.VITE_API_BASE_URL || 'http://localhost:8787';

  // Fail fast on a missing/invalid API URL instead of shipping a broken build.
  let apiOrigin: string;
  try {
    const url = new URL(apiBaseUrl);
    if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new Error('protocol');
    if (command === 'build' && mode === 'production' && url.protocol !== 'https:' && !['localhost', '127.0.0.1'].includes(url.hostname)) {
      throw new Error('Production builds must use https:// for VITE_API_BASE_URL');
    }
    apiOrigin = url.origin;
  } catch (err) {
    throw new Error(`VITE_API_BASE_URL is missing or invalid ("${apiBaseUrl}"). Set it in extension/.env.local (see .env.example). ${(err as Error).message}`);
  }

  return {
    // Inject the resolved URL so src/shared/config.ts works even without an .env file.
    define: { 'import.meta.env.VITE_API_BASE_URL': JSON.stringify(apiBaseUrl) },
    plugins: [react(), crx({ manifest: createManifest({ apiOrigin, isDevServer: command === 'serve' }) })],
    build: {
      target: 'chrome116',
      sourcemap: mode !== 'production',
      emptyOutDir: true,
    },
    server: {
      port: 5173,
      strictPort: true,
      cors: { origin: [/chrome-extension:\/\//] },
    },
  };
});
