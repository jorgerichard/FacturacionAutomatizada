import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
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


const smokeFixtures = {
  customer: 'Cliente QA navegación',
  updatedCustomer: 'Cliente QA editado',
  rut: '3-5',
  email: 'qa-navigation@example.test',
  product: 'Producto QA navegación',
  sku: 'BF-QA-NAV-PROD',
  stockName: 'Inventario QA navegación',
  stockSku: 'BF-QA-NAV-STOCK',
  salesCustomer: 'Cliente orden QA',
};

function prepareNavigationData() {
  // The product endpoint has no create route. Seed only the disposable CI database.
  assert.equal(process.env.GITHUB_ACTIONS, 'true', 'Navigation seed runs only in GitHub Actions');
  assert.equal(process.env.COMPOSE_PROJECT_NAME, 'businessflow-documents-ci',
    'Navigation seed requires the isolated CI Compose project');
  assert.ok(process.env.MYSQL_ROOT_PASSWORD, 'Missing isolated MySQL fixture password');
  const fixture = spawnSync('docker', ['compose', 'exec', '-T', '-e', 'MYSQL_PWD', 'mysql',
    'mysql', '--default-character-set=utf8mb4', '-h', '127.0.0.1', '-uroot', 'businessflow'], {
    cwd: new URL('../../', import.meta.url),
    env: { ...process.env, MYSQL_PWD: process.env.MYSQL_ROOT_PASSWORD },
    input: "INSERT INTO product_entity (name, sku, price) VALUES ('Producto QA navegación', 'BF-QA-NAV-PROD', 1200);\n"
      + "INSERT INTO inventory_item_entity (name, sku, stock, price) VALUES ('Inventario QA navegación', 'BF-QA-NAV-STOCK', 7, 1200);\n",
    encoding: 'utf8',
    timeout: 15_000,
  });
  assert.ifError(fixture.error);
  assert.equal(fixture.status, 0, 'Could not seed product and inventory in isolated MySQL');
}


function rowWith(page, text) {
  return page.getByRole('row').filter({ has: page.getByRole('cell', { name: text, exact: true }) });
}

async function runNavigationSmoke(page, nav, token) {
  const f = smokeFixtures;
  const open = (name) => nav.getByRole('button', { name: new RegExp(name) }).click();
  await open('Resumen');
  await page.getByRole('heading', { name: 'Resumen', exact: true }).waitFor();
  const summary = await api('/dashboard', { token });
  const productsCard = page.locator('article').filter({ has: page.getByText('Productos en catálogo', { exact: true }) });
  await productsCard.getByText(String(summary.productsCount), { exact: true }).waitFor();
  await page.getByRole('heading', { name: 'Clientes recientes' }).waitFor();
  await page.getByRole('heading', { name: 'Últimas facturas' }).waitFor();
  console.log('QA_NAV PASS Resumen: rendered dashboard card matches the live API');

  await open('Clientes');
  await page.getByRole('heading', { name: 'Listado de clientes' }).waitFor();
  const form = page.locator('form').filter({ has: page.getByRole('heading', { name: 'Agregar cliente' }) });
  await form.getByPlaceholder('Nombre', { exact: true }).fill(f.customer);
  await form.getByPlaceholder('RUT', { exact: true }).fill(f.rut);
  await form.getByPlaceholder('Correo', { exact: true }).fill(f.email);
  const [createdResponse] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/customers') && r.request().method() === 'POST'),
    form.getByRole('button', { name: 'Guardar cliente' }).click(),
  ]);
  assert.equal(createdResponse.status(), 201, 'Customer creation failed through BFF');
  const created = await createdResponse.json();
  const search = page.getByPlaceholder('Buscar por nombre o RUT');
  await search.fill(f.rut);
  const original = rowWith(page, f.customer);
  await original.waitFor();
  await original.getByRole('cell', { name: f.email, exact: true }).waitFor();
  await original.getByRole('button', { name: 'Editar' }).click();
  const inline = page.getByRole('row').filter({ has: page.getByRole('button', { name: 'Cancelar', exact: true }) });
  await inline.getByPlaceholder('Nombre', { exact: true }).fill(f.updatedCustomer);
  const [updatedResponse] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/customers/' + created.id) && r.request().method() === 'PUT'),
    inline.getByRole('button', { name: 'Guardar', exact: true }).click(),
  ]);
  assert.ok(updatedResponse.ok(), 'Customer update failed through BFF');
  await rowWith(page, f.updatedCustomer).waitFor();
  const persisted = (await api('/customers', { token })).find(row => row.id === created.id);
  assert.deepEqual([persisted?.name, persisted?.rut, persisted?.email], [f.updatedCustomer, f.rut, f.email]);
  console.log('QA_NAV PASS Clientes: UI create, search, update and backend readback');

  await open('Productos');
  await page.getByRole('heading', { name: 'Catálogo de productos' }).waitFor();
  const productSearch = page.getByPlaceholder('Buscar por nombre, SKU o categoría');
  await productSearch.fill(f.sku);
  await rowWith(page, f.sku).getByRole('cell', { name: f.product, exact: true }).waitFor();
  await productSearch.fill('not-a-product-fixture');
  await rowWith(page, f.sku).waitFor({ state: 'hidden' });
  assert.ok((await api('/products', { token })).some(p => p.sku === f.sku && p.name === f.product));
  console.log('QA_NAV PASS Productos: backend data renders and SKU search filters rows');

  await open('Inventario');
  await page.getByRole('heading', { name: 'Inventario', exact: true, level: 2 }).waitFor();
  await page.getByPlaceholder('Buscar por producto o SKU').fill(f.stockSku);
  const item = rowWith(page, f.stockSku);
  await item.getByRole('cell', { name: f.stockName, exact: true }).waitFor();
  await item.getByRole('cell', { name: '7', exact: true }).waitFor();
  assert.ok((await api('/inventory', { token })).some(stock => stock.sku === f.stockSku && stock.stock === 7));
  console.log('QA_NAV PASS Inventario: backend stock renders and SKU search filters rows');

  await open('Ventas');
  await page.getByRole('heading', { name: 'Órdenes de venta' }).waitFor();
  await page.getByRole('button', { name: 'Crear nueva orden' }).click();
  await page.getByPlaceholder('Cliente', { exact: true }).fill(f.salesCustomer);
  await page.getByPlaceholder('Producto', { exact: true }).fill(f.product);
  await page.getByPlaceholder('Cantidad', { exact: true }).fill('2');
  await page.getByRole('button', { name: 'Registrar orden' }).click();
  await page.getByPlaceholder('Buscar por cliente, pedido o producto').fill(f.salesCustomer);
  await rowWith(page, f.salesCustomer).getByRole('cell', { name: 'Borrador', exact: true }).waitFor();
  await page.getByRole('combobox').selectOption('Entregada');
  await rowWith(page, f.salesCustomer).waitFor({ state: 'hidden' });
  console.log('QA_NAV PASS Ventas: UI-only draft order and status filter; persistence not covered');
}

async function assertCollections(page, nav, invoice, paid) {
  await nav.getByRole('button', { name: /Cobranzas/ }).click();
  await page.getByRole('heading', { name: 'Gestión de cobros' }).waitFor();
  await page.getByPlaceholder('Buscar por cliente o factura').fill(invoice.number);
  const outstanding = rowWith(page, invoice.number);
  if (paid) {
    await outstanding.waitFor({ state: 'hidden' });
    console.log('QA_NAV PASS Cobranzas: paid invoice is removed from pending collections');
  } else {
    await outstanding.getByRole('cell', { name: 'Pendiente', exact: true }).waitFor();
    console.log('QA_NAV PASS Cobranzas: newly issued pending invoice appears in collections');
  }
}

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
  const navigationSmoke = process.env.GITHUB_ACTIONS === 'true';
  if (navigationSmoke) prepareNavigationData();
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
  if (navigationSmoke) await runNavigationSmoke(page, nav, token);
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
  if (navigationSmoke) {
    await assertCollections(page, nav, invoice, false);
    await nav.getByRole('button', { name: /Facturas/ }).click();
  }
  const invoiceRow = page.getByRole('row').filter({ has: page.getByRole('cell', { name: invoice.number, exact: true }) });
  await invoiceRow.getByRole('button', { name: 'Marcar pagada', exact: true }).click();
  await invoiceRow.getByRole('cell', { name: 'Pagada', exact: true }).waitFor();
  await saveEvidence(page, 'factura-pagada.png');
  if (navigationSmoke) await assertCollections(page, nav, invoice, true);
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
