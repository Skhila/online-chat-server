import { defineConfig, devices } from '@playwright/test';

// Base URL of a running stack (docker compose). Each parallel stack uses its own WEB_PORT,
// so point the suite at it: E2E_BASE_URL=http://localhost:8081 npm test
const baseURL = process.env.E2E_BASE_URL ?? 'http://localhost:8080';

export default defineConfig({
  testDir: './tests',
  workers: 1,
  retries: 0,
  reporter: 'list',
  use: {
    baseURL,
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
