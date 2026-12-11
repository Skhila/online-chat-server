import { expect, test } from '@playwright/test';

// Proves the suite reaches the stack at E2E_BASE_URL; feature suites live next to this file.
test('sign-in page loads from the configured base URL', async ({ page }) => {
  await page.goto('/sign-in');
  await expect(page.getByLabel('Email')).toBeVisible();
});
