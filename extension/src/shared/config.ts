/** API base URL, injected at build time from VITE_API_BASE_URL (see .env / vite.config.ts). */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL.replace(/\/+$/, '');

// Local vision models (Ollama) can take a minute or more per receipt on modest GPUs.
export const REQUEST_TIMEOUT_MS = 180_000;
