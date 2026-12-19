import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const require = createRequire(import.meta.url);
const { chromium } = require(process.env.PLAYWRIGHT_PACKAGE || 'playwright');
const base = 'http://127.0.0.1:3000';
const mailbox = 'browser-ci@example.test';
const screenshots = process.env.BUSINESSFLOW_UI_EVIDENCE;
const { BUSINESSFLOW_SEED_ADMIN_USERNAME: username, BUSINESSFLOW_SEED_ADMIN_PASSWORD: password } = process.env;

async function retry(check, message, timeout = 30_000) {
  const deadline = Date.now() + timeout;
  let lastFailure;
  do {
    try {
      const value = await check();
      if (value) return value;
    } catch (error) {
      lastFailure = error;
    }
    await delay(500);
  } while (Date.now() <= deadline);
  throw new Error(message, { cause: lastFailure });
}

async function api(path, { method = 'GET', data, token } = {}) {
  const headers = {};
  if (data !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch('http://127.0.0.1:8090/api' + path,
    { method, headers, body: data === undefined ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(8000) });
  assert.ok(response.ok, `${method} ${path}: HTTP ${response.status}`);
  return response.json();
}

async function captured() {
  const response = await fetch('http://127.0.0.1:8025/api/v1/messages',
    { signal: AbortSignal.timeout(8000) });
  assert.ok(response.ok, 'Test inbox is not available');
  return ((await response.json()).messages || [])
    .filter(message => message.To.some(address => address.Address === mailbox));
}

async function saveEvidence(page, filename) {
  if (screenshots) await page.screenshot({ path: join(screenshots, filename), animations: 'disabled' });
}

async function downloadPdf(page, row, kind) {
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    row.getByRole('button', { name: new RegExp(`Descargar PDF de ${kind} `) }).click(),
  ]);
  const filename = download.suggestedFilename();
  assert.match(filename, new RegExp(`^${kind}-.+\\.pdf$`));
  const file = await readFile(await download.path());
  assert.equal(file.subarray(0, 5).toString(), '%PDF-');
  return filename;
}

async function sendDocument(page, row, filename, kind, count, testCancel = false) {
  const open = row.getByRole('button', { name: 'Enviar por correo', exact: true });
  const dialog = page.getByRole('dialog', { name: 'Confirmar envío de documento' });
  await open.click();
  await dialog.getByText(mailbox, { exact: true }).waitFor();
  await dialog.getByText(filename, { exact: true }).waitFor();
  assert.equal((await captured()).length, count, 'Preview sent a message');
  if (testCancel) {
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
    await dialog.waitFor({ state: 'hidden' });
    assert.equal((await captured()).length, count, 'Cancel sent a message');
    await open.click();
    await dialog.getByText(filename, { exact: true }).waitFor();
  }
  await saveEvidence(page, kind + '-confirmacion.png');
  await dialog.getByRole('button', { name: 'Confirmar envío', exact: true }).click();
  await row.getByRole('status').getByText('El servidor de correo aceptó el envío.', { exact: true }).waitFor();
  await retry(async () => (await captured()).length === count + 1, `${kind} did not arrive in the test inbox`);
  console.log(`Verified from the browser: downloaded ${kind}, confirmed recipient and attachment, received email`);
}

assert.match(username ?? '', /@example\.test$/, 'CI must use a synthetic admin email');
assert.ok(password, 'Missing seeded CI password');
const vite = spawn(process.execPath, ['node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--strictPort'], {
  cwd: new URL('../', import.meta.url),
  stdio: 'inherit',
  env: { ...process.env, NODE_OPTIONS: '--dns-result-order=ipv4first', VITE_API_BASE_URL: '' },
});
let browser;
try {
  await retry(async () => (await fetch(base, { signal: AbortSignal.timeout(4000) })).ok, 'Frontend did not start');
  const { token } = await api('/auth/login', { method: 'POST', data: { username, password } });
  const customer = await api('/customers', { method: 'POST', token,
    data: { name: 'Cliente de prueba navegador', rut: '2-7', email: mailbox } });
  if (screenshots) await mkdir(screenshots, { recursive: true });
  browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1440, height: 1050 }, acceptDownloads: true });
  page.setDefaultTimeout(30_000);
  await page.goto(base);
  await page.getByPlaceholder('tu@empresa.cl', { exact: true }).fill(username);
  await page.locator('input[type=password]').fill(password);
  await page.getByRole('button', { name: 'Entrar al panel' }).click();
  await page.getByRole('button', { name: 'Cerrar sesión' }).waitFor();
  const nav = page.getByRole('navigation');
  await nav.getByRole('button', { name: /Facturas/ }).click();
  const invoiceForm = page.locator('form').filter({ has: page.getByRole('heading', { name: 'Emitir factura' }) });
  await invoiceForm.locator('select').selectOption(String(customer.id));
  await invoiceForm.getByPlaceholder('Total', { exact: true }).fill('15000');
  const [createResponse] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith('/api/invoices') && response.request().method() === 'POST'),
    invoiceForm.getByRole('button', { name: 'Emitir factura', exact: true }).click(),
  ]);
  assert.ok(createResponse.ok(), 'Could not issue invoice from the browser');
  const invoice = await createResponse.json();
  assert.equal(invoice.paymentStatus, 'Pendiente');
  const invoiceRow = page.getByRole('row').filter({ has: page.getByRole('cell', { name: invoice.number, exact: true }) });
  await invoiceRow.getByRole('button', { name: 'Marcar pagada', exact: true }).click();
  await invoiceRow.getByRole('cell', { name: 'Pagada', exact: true }).waitFor();
  await saveEvidence(page, 'factura-pagada.png');
  assert.equal((await captured()).length, 0, 'Paying the invoice sent an automatic message');

  // Do not reload or open a second tab: the receipt must appear in the running app.
  await nav.getByRole('button', { name: /Boletas/ }).click();
  const receiptRow = page.getByRole('row').filter({
    has: page.getByRole('cell', { name: String(invoice.id), exact: true }),
  });
  await page.getByPlaceholder('Buscar boleta por ID, factura o cliente').fill(String(invoice.id));
  // The search can match a customer or unrelated ID as well; confirm the real invoice relation via API.
  await retry(async () => {
    const receipts = await api('/receipts', { token });
    return receipts.some(receipt => String(receipt.invoiceId) === String(invoice.id));
  }, 'The paid invoice did not produce a receipt');
  await retry(async () => {
    const receipts = await api('/receipts', { token });
    const matching = receipts.filter(receipt => String(receipt.invoiceId) === String(invoice.id));
    if (matching.length !== 1) throw new Error('Expected one receipt for the browser invoice');
    const row = receiptRow.filter({ has: page.getByRole('cell', { name: matching[0].id, exact: true }) });
    if (!(await row.isVisible())) return false;
    return row;
  }, 'Receipt did not appear in Boletas without reloading');

  await nav.getByRole('button', { name: /Facturas/ }).click();
  const invoiceFile = await downloadPdf(page, invoiceRow, 'factura');
  await sendDocument(page, invoiceRow, invoiceFile, 'factura', 0, true);
  await nav.getByRole('button', { name: /Boletas/ }).click();
  const [receipt] = (await api('/receipts', { token }))
    .filter(receipt => String(receipt.invoiceId) === String(invoice.id));
  const exactReceiptRow = receiptRow.filter({ has: page.getByRole('cell', { name: receipt.id, exact: true }) });
  const receiptFile = await downloadPdf(page, exactReceiptRow, 'boleta');
  await sendDocument(page, exactReceiptRow, receiptFile, 'boleta', 1);
  const matched = (await api('/receipts', { token })).filter(receipt => String(receipt.invoiceId) === String(invoice.id));
  assert.equal(matched.length, 1);
  await exactReceiptRow.getByRole('button', { name: 'Ver historial de correo' }).click();
  await exactReceiptRow.getByText(/Aceptado por el servidor de correo/).waitFor();
  await saveEvidence(page, 'boleta-historial.png');
  const entries = await api('/document-emails/factura/' + invoice.id + '/history', { token });
  assert.equal(entries.length, 1, 'Cancel must not leave a delivery attempt');
  assert.equal(entries[0].state, 'SMTP_ACCEPTED');
  assert.equal(typeof entries[0].startedAt, 'string');
  assert.equal(Object.hasOwn(entries[0], 'recipient'), false);

  // Standard operators keep read access but cannot send a document.
  const operator = process.env.BUSINESSFLOW_SEED_USER_USERNAME;
  const operatorPassword = process.env.BUSINESSFLOW_SEED_USER_PASSWORD;
  assert.match(operator ?? '', /@example\.test$/);
  const operatorPage = await browser.newPage();
  operatorPage.setDefaultTimeout(30_000);
  await operatorPage.goto(base);
  await operatorPage.getByPlaceholder('tu@empresa.cl', { exact: true }).fill(operator);
  await operatorPage.locator('input[type=password]').fill(operatorPassword);
  await operatorPage.getByRole('button', { name: 'Entrar al panel' }).click();
  await operatorPage.getByText('Rol: Usuario', { exact: true }).waitFor();
  await operatorPage.getByRole('navigation').getByRole('button', { name: /Facturas/ }).click();
  const operatorInvoice = operatorPage.getByRole('row').filter({
    has: operatorPage.getByRole('cell', { name: invoice.number, exact: true }),
  });
  assert.equal(await downloadPdf(operatorPage, operatorInvoice, 'factura'), invoiceFile);
  assert.equal(await operatorInvoice.getByRole('button', { name: 'Enviar por correo', exact: true }).count(), 0);
  const { token: operatorToken } = await api('/auth/login', {
    method: 'POST', data: { username: operator, password: operatorPassword },
  });
  assert.equal(await operatorInvoice.getByRole('button', { name: 'Ver historial de correo' }).count(), 0);
  const unauthorizedHistory = await fetch('http://127.0.0.1:8090/api/document-emails/factura/' + invoice.id + '/history',
    { headers: { Authorization: 'Bearer ' + operatorToken }, signal: AbortSignal.timeout(8000) });
  assert.equal(unauthorizedHistory.status, 403);
  const previewPath = '/document-emails/factura/' + invoice.id + '/preview';
  const draft = await api(previewPath, { method: 'POST', token });
  assert.equal(draft.recipient, mailbox);
  const attempt = (path, authorization, body) => fetch('http://127.0.0.1:8090/api' + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(authorization ? { Authorization: 'Bearer ' + authorization } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(8000),
  });
  assert.equal((await attempt(previewPath, undefined)).status, 401);
  assert.equal((await attempt(previewPath, operatorToken)).status, 403);
  assert.equal((await attempt('/document-emails/send', operatorToken, { previewId: draft.previewId })).status, 403);
  assert.equal((await captured()).length, 2, 'A denied request must not create a message');
  console.log('Verified: operator downloads PDF, has no send button and cannot preview or confirm email');
} finally {
  if (browser) await browser.close();
  vite.kill();
}
