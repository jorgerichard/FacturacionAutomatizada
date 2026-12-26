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
  productPrice: 1234.56,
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
    input: "INSERT INTO product_entity (name, sku, price) VALUES ('Producto QA navegación', 'BF-QA-NAV-PROD', 1234.56);\n"
      + "INSERT INTO product_entity (name, sku, price) VALUES ('Producto QA sin stock exacto', 'BF-QA-MISSING', 100), ('Producto QA SKU único', 'BF-QA-DUP', 100), ('Producto QA reposición', 'BF-QA-CANCEL-IDENTITY', 200);\n"
      + "INSERT INTO inventory_item_entity (name, sku, stock, price) VALUES ('Inventario QA navegación', 'BF-QA-NAV-STOCK', 7, 1200), ('Stock ventas QA', 'BF-QA-NAV-PROD', 20, 1234.56), ('Variante de caso QA', 'bf-qa-missing', 6, 100), ('Stock único QA', 'BF-QA-DUP', 5, 100), ('Stock QA reposición', 'BF-QA-CANCEL-IDENTITY', 8, 200);\n"
      + "INSERT INTO sales_order_entity (customer_name, product_id, product_name, product_sku, quantity, unit_price, total, status) SELECT 'Orden histórica QA', id, name, sku, 5, price, price * 5, 'Confirmada' FROM product_entity WHERE sku = 'BF-QA-NAV-PROD';\n"
      + "INSERT INTO sales_order_entity (customer_name, product_id, product_name, product_sku, quantity, unit_price, total, status, inventory_applied) SELECT 'Confirmada anterior QA', id, name, sku, 1, price, price, 'Confirmada', TRUE FROM product_entity WHERE sku = 'BF-QA-NAV-PROD';\n",
    encoding: 'utf8',
    timeout: 15_000,
  });
  assert.ifError(fixture.error);
  assert.equal(fixture.status, 0, 'Could not seed product and inventory in isolated MySQL: ' + fixture.stderr);
  // New MySQL migration forbids the deliberately ambiguous fixture used before M3.
  // The legacy ambiguous-row guard remains covered by InventoryMovementIntegrationTest.
  const duplicate = spawnSync('docker', ['compose', 'exec', '-T', '-e', 'MYSQL_PWD', 'mysql',
    'mysql', '-h', '127.0.0.1', '-uroot', 'businessflow'], {
    cwd: new URL('../../', import.meta.url),
    env: { ...process.env, MYSQL_PWD: process.env.MYSQL_ROOT_PASSWORD },
    input: "INSERT INTO inventory_item_entity(name,sku,stock,price) VALUES ('Duplicate rejected QA','BF-QA-DUP',6,100);",
    encoding: 'utf8', timeout: 15_000,
  });
  assert.ifError(duplicate.error);
  assert.notEqual(duplicate.status, 0, 'Duplicate stock row must be rejected by MySQL');
  assert.match(duplicate.stderr, /ERROR 1062.*uk_inventory_item_sku/);
  console.log('QA_M3_DB_UNIQUE PASS duplicate stock SQL blocked by the unique key');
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
  const monthlyCard = page.locator('article').filter({ has: page.getByText('Cobrado este mes', { exact: true }) });
  assert.equal(summary.monthlySales, null, 'Sales and confirmed payments are not the same KPI');
  assert.ok(Number.isFinite(summary.collectedThisMonth), 'The collected KPI must be reachable');
  const formatCollected = amount => '$' + amount.toLocaleString('es-CL', { maximumFractionDigits: 4 });
  await monthlyCard.getByText(formatCollected(summary.collectedThisMonth), { exact: true }).waitFor();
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
  const customerRow = rowWith(page, f.updatedCustomer);
  await customerRow.getByRole('button', { name: 'Archivar', exact: true }).click();
  await customerRow.getByText('Archivado', { exact: true }).waitFor();
  assert.equal((await api('/customers', { token })).find(row => row.id === created.id).active, false);
  await customerRow.getByRole('button', { name: 'Reactivar', exact: true }).click();
  await customerRow.getByText('Activo', { exact: true }).waitFor();
  assert.equal((await api('/customers', { token })).find(row => row.id === created.id).active, true);
  console.log('QA_CUSTOMER_ARCHIVE_UI PASS archive/reactivate preserves identity and customer data');

  await open('Resumen');
  assert.ok(Number.isInteger(summary.customersCount), 'The live customer counter was unavailable');
  const customerCard = page.locator('article').filter({ has: page.getByText('Clientes activos', { exact: true }) });
  await customerCard.getByText(String(summary.customersCount + 1), { exact: true }).waitFor();
  await monthlyCard.getByText(formatCollected(summary.collectedThisMonth), { exact: true }).waitFor();
  console.log('QA_DASHBOARD PASS customer KPI refreshes; creating a customer leaves collections unchanged');

  await open('Productos');
  await page.getByRole('heading', { name: 'Catálogo de productos' }).waitFor();
  const productSearch = page.getByPlaceholder('Buscar por nombre, SKU o categoría');
  await productSearch.fill(f.sku);
  await rowWith(page, f.sku).getByRole('cell', { name: f.product, exact: true }).waitFor();
  await productSearch.fill('not-a-product-fixture');
  await rowWith(page, f.sku).waitFor({ state: 'hidden' });
  const catalogueItem = (await api('/products', { token })).find(p => p.sku === f.sku && p.name === f.product);
  assert.ok(catalogueItem);
  console.log('QA_NAV PASS Productos: backend data renders and SKU search filters rows');

  // Compare the browser write and both authoritative API/MySQL reads in the disposable CI stack.
  assert.equal(process.env.GITHUB_ACTIONS, 'true');
  assert.equal(process.env.COMPOSE_PROJECT_NAME, 'businessflow-documents-ci');
  assert.ok(process.env.MYSQL_ROOT_PASSWORD);
  const readCatalogPrice = () => {
    const result = spawnSync('docker', ['compose', 'exec', '-T', '-e', 'MYSQL_PWD', 'mysql',
      'mysql', '-h', '127.0.0.1', '-uroot', '-sN', 'businessflow'], {
      cwd: new URL('../../', import.meta.url),
      env: { ...process.env, MYSQL_PWD: process.env.MYSQL_ROOT_PASSWORD },
      input: "SELECT price FROM product_entity WHERE sku='BF-QA-NAV-PROD';\n",
      encoding: 'utf8', timeout: 15_000,
    });
    assert.ifError(result.error);
    assert.equal(result.status, 0, 'Could not read the catalog fixture from isolated MySQL');
    const rows = result.stdout.trim().split(/\r?\n/);
    assert.equal(rows.length, 1);
    return rows[0];
  };
  assert.equal(readCatalogPrice(), '1234.5600');
  const fixturePrice = '999999999999999.9999';
  try {
    await productSearch.fill(f.sku);
    const catalogRow = rowWith(page, f.sku);
    await catalogRow.getByRole('button', { name: 'Editar', exact: true }).click();
    const editing = page.getByRole('row').filter({ has: page.getByRole('button', { name: 'Cancelar', exact: true }) });
    await editing.getByPlaceholder('Precio', { exact: true }).fill('999999999999999,9999');
    const [updatedCatalog] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/products/' + catalogueItem.id) && r.request().method() === 'PUT'),
      editing.getByRole('button', { name: 'Guardar', exact: true }).click(),
    ]);
    assert.ok(updatedCatalog.ok());
    const apiPrice = (await api('/products', { token })).find(p => p.id === catalogueItem.id).priceExact;
    assert.equal(apiPrice, fixturePrice);
    assert.equal(readCatalogPrice(), fixturePrice);
    await rowWith(page, f.sku).getByRole('cell', { name: '$999.999.999.999.999,9999', exact: true }).waitFor();
    console.log('QA_CATALOG_DECIMAL_UI PASS maximum exact price edited with decimal comma and preserved in MySQL');
  } finally {
    await api('/products/' + catalogueItem.id, { method: 'PUT', token,
      data: { name: f.product, sku: f.sku, price: f.productPrice } });
    assert.equal(readCatalogPrice(), '1234.5600');
  }
  await reloadDiagnosticPage(page);
  console.log('QA_CATALOG_DATA PASS browser edit persisted in MySQL product_entity and product fixture restored');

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
  await page.getByRole('combobox', { name: 'Cliente de la orden' }).selectOption('prospect');
    await page.getByPlaceholder('Cliente', { exact: true }).fill(f.salesCustomer);
  await page.getByRole('combobox', { name: 'Producto de la orden' }).selectOption({ label: `${f.product} (${f.sku})` });
  await page.getByPlaceholder('Cantidad', { exact: true }).fill('2');
  await page.getByRole('button', { name: 'Registrar orden' }).click();
  await page.getByPlaceholder('Buscar por cliente, pedido o producto').fill(f.salesCustomer);
  await rowWith(page, f.salesCustomer).getByRole('cell', { name: 'Borrador', exact: true }).waitFor();
  await page.getByRole('combobox').selectOption('Entregada');
  await rowWith(page, f.salesCustomer).waitFor({ state: 'hidden' });
  console.log('QA_NAV PASS Ventas: draft order via backend and status filter');

  await open('Cotizaciones');
  await page.getByRole('heading', { name: 'Crear cotización', exact: true }).waitFor();
  const quoteCustomer = f.updatedCustomer;
  const quoteForm = page.locator('form').filter({ has: page.getByRole('heading', { name: 'Crear cotización' }) });
  await quoteForm.getByRole('combobox', { name: 'Cliente de la cotización' }).selectOption(String(created.id));
  await quoteForm.getByRole('combobox', { name: 'Producto de la cotización' }).selectOption(String(catalogueItem.id));
  await quoteForm.getByPlaceholder('Cantidad', { exact: true }).fill('2');
  const [quoteResponse] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/quotations') && r.request().method() === 'POST'),
    quoteForm.getByRole('button', { name: 'Guardar cotización', exact: true }).click(),
  ]);
  assert.equal(quoteResponse.status(), 201);
  const quote = await quoteResponse.json();
  assert.equal(quote.total, f.productPrice * 2);
  assert.equal(quote.customerId, created.id);
  const beforeStock = (await api('/inventory', { token })).find(x => x.sku === f.sku).stock;
  const [converted] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/quotations/' + quote.id + '/convert') && r.request().method() === 'POST'),
    rowWith(page, quoteCustomer).getByRole('button', { name: 'Convertir a venta (borrador)', exact: true }).click(),
  ]);
  assert.equal(converted.status(), 200);
  const sale = await converted.json();
  assert.equal(sale.quotationId, quote.id);
  assert.equal(sale.customerId, created.id);
  await rowWith(page, quoteCustomer).getByRole('cell', { name: 'Borrador', exact: true }).waitFor();
  await rowWith(page, quoteCustomer).getByRole('cell', { name: 'Cotización #' + quote.id, exact: true }).waitFor();
  assert.equal((await api('/inventory', { token })).find(x => x.sku === f.sku).stock, beforeStock);
  await open('Cotizaciones');
  await rowWith(page, quoteCustomer).getByRole('cell', { name: 'Orden #' + sale.id, exact: true }).waitFor();
  console.log('QA_M4_UI PASS quotation creation, real amount, traceable draft conversion and zero stock side effects');
}

async function assertOverdueFilter(page, invoice) {
  assert.equal(process.env.GITHUB_ACTIONS, 'true');
  assert.equal(process.env.COMPOSE_PROJECT_NAME, 'businessflow-documents-ci');
  assert.ok(Number.isSafeInteger(invoice.id) && invoice.id > 0);
  const fixture = spawnSync('docker', ['compose', 'exec', '-T', '-e', 'MYSQL_PWD', 'mysql',
    'mysql', '-h', '127.0.0.1', '-uroot', 'billing_db'], {
    cwd: new URL('../../', import.meta.url),
    env: { ...process.env, MYSQL_PWD: process.env.MYSQL_ROOT_PASSWORD },
    input: "UPDATE billing_invoices SET due_date = '01/01/2020' WHERE id = " + invoice.id + ";\n",
    encoding: 'utf8', timeout: 15_000,
  });
  assert.ifError(fixture.error);
  assert.equal(fixture.status, 0, 'Could not set overdue date in isolated MySQL');
  await page.reload();
  await page.getByRole('navigation').getByRole('button', { name: /Cobranzas/ }).click();
  await page.getByPlaceholder('Buscar por cliente o factura').fill(invoice.number);
  const filter = page.getByRole('combobox', { name: 'Estado de cobranza', exact: true });
  const row = rowWith(page, invoice.number);
  await filter.selectOption('Vencida');
  await row.getByRole('cell', { name: 'Vencida', exact: true }).waitFor();
  await filter.selectOption('Pendiente');
  await row.waitFor({ state: 'hidden' });
  await filter.selectOption('Todos');
  console.log('QA_COLLECTIONS PASS real overdue fixture appears only in the correct filter');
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


function reportPersistence(caseId, status, details) {
  // A diagnostic result is not an acceptance-test pass or a suite waiver.
  console.log('QA_FINDING ' + caseId + ' status=' + status + ' ' + details);
  if (status !== 'PERSISTED') {
    console.warn('::warning title=BusinessFlow ' + caseId + '::' + status + ' ' + details);
  }
}

async function withDiagnosticPage(browser, caseId, check, strict = false) {
  const page = await browser.newPage();
  page.setDefaultTimeout(15_000);
  try {
    await page.goto(base);
    await page.getByPlaceholder('tu@empresa.cl', { exact: true }).fill(username);
    await page.locator('input[type=password]').fill(password);
    const [inventoryResponse] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/inventory') && r.request().method() === 'GET'),
      page.getByRole('button', { name: 'Entrar al panel' }).click(),
    ]);
    assert.ok(inventoryResponse.ok(), 'Could not load the lab inventory on login');
    await page.getByRole('button', { name: 'Cerrar sesión' }).waitFor();
    await check(page);
  } catch (err) {
    if (strict) throw err;
    // Keep diagnostics non-blocking, but explicitly record a broken or incomplete probe.
    reportPersistence(caseId, 'INCONCLUSIVE', 'diagnostic_error=' + err.name);
  } finally {
    await page.close();
  }
}

async function reloadDiagnosticPage(page) {
  const [response] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/inventory') && r.request().method() === 'GET'),
    page.reload(),
  ]);
  assert.ok(response.ok(), 'Could not reload lab inventory');
  await page.getByRole('button', { name: 'Cerrar sesión' }).waitFor();
}

async function verifyInventoryMovement(browser, token) {
  await withDiagnosticPage(browser, 'QA-042', async page => {
    const f = smokeFixtures;
    const openInventory = () => page.getByRole('navigation').getByRole('button', { name: /Inventario/ }).click();
    const fromServer = async () => (await api('/inventory', { token }))
      .find(item => item.sku === f.stockSku)?.stock;

    await openInventory();
    await page.getByPlaceholder('Buscar por producto o SKU').fill(f.stockSku);
    const row = rowWith(page, f.stockSku);
    await row.waitFor();
    const stockCell = row.getByRole('cell').nth(2);
    const initial = Number(await stockCell.innerText());
    assert.equal(initial, 7, 'Unexpected isolated inventory fixture');
    assert.equal(await fromServer(), initial);

    const quantity = 3;
    await page.getByPlaceholder('SKU exacto', { exact: true }).fill(f.stockSku);
    await page.getByPlaceholder('Cantidad', { exact: true }).fill(String(quantity));
    const [saved] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/inventory/movements') && r.request().method() === 'POST'),
      page.getByRole('button', { name: 'Registrar movimiento', exact: true }).click(),
    ]);
    assert.equal(saved.status(), 200, 'Movement must be confirmed by the real BFF');
    assert.equal((await saved.json()).stock, initial + quantity);
    await page.getByText('Movimiento de inventario registrado.', { exact: true }).waitFor();
    await row.getByRole('cell', { name: String(initial + quantity), exact: true }).waitFor();
    const immediate = Number(await stockCell.innerText());
    const apiBeforeReload = await fromServer();

    await reloadDiagnosticPage(page);
    await openInventory();
    await page.getByPlaceholder('Buscar por producto o SKU').fill(f.stockSku);
    await row.waitFor();
    const reloaded = Number(await stockCell.innerText());
    const apiAfterReload = await fromServer();
    assert.ok(Number.isFinite(reloaded) && Number.isFinite(apiAfterReload), 'Missing stock observation');

    assert.deepEqual([immediate, apiBeforeReload, reloaded, apiAfterReload], [10, 10, 10, 10],
      'The updated stock must persist through the API and after reload');

    await page.getByPlaceholder('SKU exacto', { exact: true }).fill(f.stockSku);
    await page.getByRole('combobox', { name: 'Tipo de movimiento' }).selectOption('OUT');
    await page.getByPlaceholder('Cantidad', { exact: true }).fill('11');
    const [rejected] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/inventory/movements') && r.request().method() === 'POST'),
      page.getByRole('button', { name: 'Registrar movimiento', exact: true }).click(),
    ]);
    assert.equal(rejected.status(), 409, 'An excessive exit must be rejected');
    await page.getByText('Stock insuficiente para registrar la salida.', { exact: true }).waitFor();
    assert.equal(Number(await stockCell.innerText()), 10);
    assert.equal(await fromServer(), 10);
    reportPersistence('QA-042', 'PERSISTED',
      'initial=7 ui_after=10 api_after_action=10 ui_after_reload=10 api_after_reload=10 excessive_exit=409');
  }, true);
}

async function verifySalesOrder(browser, token, attempt, operatorToken) {
  await withDiagnosticPage(browser, 'QA-046', async page => {
    const f = smokeFixtures;
    const customer = 'Cliente persistencia orden QA';
    const product = (await api('/products', { token })).find(item => item.sku === f.sku);
    assert.equal(product?.price, f.productPrice);
    const openSales = () => page.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    const sale = { customerName: customer, productId: product.id, quantity: 3, status: 'Borrador' };
    assert.equal((await attempt('/sales-orders', undefined, sale)).status, 401);
    assert.equal((await attempt('/sales-orders', operatorToken, sale)).status, 403);
    for (const quantity of [0, -1, 1.5]) {
      assert.equal((await attempt('/sales-orders', token, { ...sale, quantity })).status, 400);
    }
    assert.equal((await attempt('/sales-orders', token, { ...sale, productId: 2147483647 })).status, 404);
    assert.equal((await api('/sales-orders', { token })).filter(item => item.customer === customer).length, 0);

    await openSales();
    await page.getByRole('heading', { name: 'Órdenes de venta' }).waitFor();
    await page.getByRole('button', { name: 'Crear nueva orden' }).click();
    await page.getByRole('combobox', { name: 'Cliente de la orden' }).selectOption('prospect');
    await page.getByPlaceholder('Cliente', { exact: true }).fill(customer);
    await page.getByRole('combobox', { name: 'Producto de la orden' }).selectOption(String(product.id));
    await page.getByPlaceholder('Cantidad', { exact: true }).fill('3');
    const [saved] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/sales-orders') && r.request().method() === 'POST'),
      page.getByRole('button', { name: 'Registrar orden' }).click(),
    ]);
    assert.equal(saved.status(), 201);
    const created = await saved.json();
    assert.ok(Number.isSafeInteger(created.id) && created.id > 0);
    assert.deepEqual([created.quantity, created.productId, created.unitPrice, created.total], [3, product.id, 1234.56, 3703.68]);
    const row = rowWith(page, customer);
    const totalLabel = '$' + Number(3703.68).toLocaleString('es-CL', { maximumFractionDigits: 4 });
    await row.getByRole('cell', { name: '#' + created.id, exact: true }).waitFor();
    await row.getByRole('cell', { name: totalLabel, exact: true }).waitFor();
    await row.getByRole('cell', { name: '3', exact: true }).waitFor();
    assert.equal(await row.count(), 1);

    try {
      await api('/products/' + product.id, { method: 'PUT', token, data: { name: f.product, sku: f.sku, price: 2000 } });
      const [loaded] = await Promise.all([
        page.waitForResponse(r => r.url().endsWith('/api/sales-orders') && r.request().method() === 'GET'),
        page.reload(),
      ]);
      assert.ok(loaded.ok());
      const persisted = (await loaded.json()).filter(item => item.customer === customer);
      assert.equal(persisted.length, 1);
      assert.deepEqual([persisted[0].id, persisted[0].status, persisted[0].quantity,
        persisted[0].unitPrice, persisted[0].total], [created.id, 'Borrador', 3, 1234.56, 3703.68]);
      await openSales();
      await row.getByRole('cell', { name: '#' + created.id, exact: true }).waitFor();
      await row.getByRole('cell', { name: totalLabel, exact: true }).waitFor();
      assert.equal(await row.count(), 1);
    } finally {
      await api('/products/' + product.id, { method: 'PUT', token,
        data: { name: f.product, sku: f.sku, price: f.productPrice } });
    }
    reportPersistence('QA-046', 'PERSISTED', 'same_id_after_reload=true rows_after_reload=1');
    console.log('QA_SALES PASS exact catalogue price snapshot; invalid quantities and unknown product rejected; HTTP 401/403 enforced');
  }, true);
}

async function verifySalesStockDeduction(browser, token, attempt, operatorToken, operatorPage) {
  await withDiagnosticPage(browser, 'QA-SALES-STOCK', async page => {
    const sku = smokeFixtures.sku;
    const catalogue = await api('/products', { token });
    const product = catalogue.find(item => item.sku === sku);
    const stock = async () => (await api('/inventory', { token })).find(item => item.sku === sku).stock;
    const orderById = async id => (await api('/sales-orders', { token })).find(item => item.id === id);
    const create = (customerName, quantity, productId = product.id) => api('/sales-orders', {
      method: 'POST', token, data: { customerName, productId, quantity, status: 'Borrador' },
    });
    const path = id => '/sales-orders/' + id + '/confirm';
    const confirm = (id, credential = token) => attempt(path(id), credential);
    const baselineDocuments = await Promise.all(['/invoices', '/receipts'].map(async endpoint =>
      (await api(endpoint, { token })).map(item => String(item.id)).sort()));
    const baselineMessages = (await captured()).length;
    assert.equal(await stock(), 20);
    assert.equal((await attempt('/sales-orders', token, {
      customerName: 'Bypass QA', productId: product.id, quantity: 1, status: 'Confirmada',
    })).status, 400);
    const historical = (await api('/sales-orders', { token })).find(item => item.customer === 'Orden histórica QA');
    assert.equal(historical.inventoryApplied, false);
    assert.equal((await confirm(historical.id)).status, 409);
    assert.deepEqual([await stock(), (await orderById(historical.id)).status], [20, 'Confirmada']);

    const draft = await create('Confirmación UI QA', 2);
    const concurrent = await create('Confirmación concurrente QA', 4);
    const excessive = await create('Stock insuficiente QA', 25);
    const missing = await create('SKU inexistente QA', 1, catalogue.find(item => item.sku === 'BF-QA-MISSING').id);
    const rejectedStockBefore = (await api('/inventory', { token }))
      .filter(item => item.sku === 'bf-qa-missing' || item.sku === 'BF-QA-DUP')
      .map(item => [item.id, item.stock]).sort();
    assert.equal(await stock(), 20, 'Creating drafts must not affect stock');
    assert.equal((await attempt(path(draft.id), undefined)).status, 401);
    assert.equal((await confirm(draft.id, operatorToken)).status, 403);
    assert.equal((await confirm(excessive.id)).status, 409);
    assert.equal((await confirm(missing.id)).status, 404);
    for (const item of [excessive, missing]) {
      const rejected = await orderById(item.id);
      assert.deepEqual([rejected.status, rejected.inventoryApplied], ['Borrador', false]);
    }
    assert.deepEqual((await api('/inventory', { token }))
      .filter(item => item.sku === 'bf-qa-missing' || item.sku === 'BF-QA-DUP')
      .map(item => [item.id, item.stock]).sort(), rejectedStockBefore);
    assert.equal(await stock(), 20);

    const openSales = () => page.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    await Promise.all([
      page.waitForResponse(res => res.url().endsWith('/api/sales-orders') && res.request().method() === 'GET'),
      page.reload(),
    ]);
    await openSales();
    await rowWith(page, historical.customer).getByText('Orden histórica: sin descuento automático', { exact: true }).waitFor();
    const uiOrder = rowWith(page, draft.customer);
    const confirmation = uiOrder.getByRole('button', { name: 'Confirmar orden y descontar stock' });
    page.once('dialog', dialog => dialog.dismiss());
    await confirmation.click();
    assert.equal(await stock(), 20);
    assert.equal((await orderById(draft.id)).status, 'Borrador');
    page.once('dialog', dialog => dialog.accept());
    const [confirmed, refreshed] = await Promise.all([
      page.waitForResponse(res => res.url().endsWith('/api' + path(draft.id)) && res.request().method() === 'POST'),
      page.waitForResponse(res => res.url().endsWith('/api/inventory') && res.request().method() === 'GET'),
      confirmation.click(),
    ]);
    assert.ok(confirmed.ok() && refreshed.ok());
    await uiOrder.getByRole('cell', { name: 'Confirmada', exact: true }).waitFor();
    await uiOrder.getByText('Stock descontado', { exact: true }).waitFor();
    assert.equal(await stock(), 18);
    await page.getByRole('navigation').getByRole('button', { name: /Inventario/ }).click();
    await rowWith(page, sku).getByRole('cell', { name: '18', exact: true }).waitFor();

    const repeated = await Promise.all(Array.from({ length: 4 }, () => confirm(concurrent.id)));
    assert.deepEqual(repeated.map(result => result.status), [200, 200, 200, 200]);
    for (const result of repeated) {
      const same = await result.json();
      assert.deepEqual([same.id, same.status, same.inventoryApplied], [concurrent.id, 'Confirmada', true]);
    }
    assert.equal(await stock(), 14, 'Concurrent confirmation must deduct once');
    assert.equal((await confirm(concurrent.id)).status, 200);
    assert.equal(await stock(), 14, 'A deliberate retry must not deduct twice');

    const [savedOrders] = await Promise.all([
      page.waitForResponse(res => res.url().endsWith('/api/sales-orders') && res.request().method() === 'GET'),
      page.reload(),
    ]);
    assert.ok(savedOrders.ok());
    await openSales();
    await rowWith(page, concurrent.customer).getByRole('cell', { name: '#' + concurrent.id, exact: true }).waitFor();
    await rowWith(page, concurrent.customer).getByText('Stock descontado', { exact: true }).waitFor();
    await page.getByRole('navigation').getByRole('button', { name: /Inventario/ }).click();
    await rowWith(page, sku).getByRole('cell', { name: '14', exact: true }).waitFor();
    await operatorPage.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    assert.equal(await operatorPage.getByRole('button', { name: 'Confirmar orden y descontar stock' }).count(), 0);

    assert.deepEqual(await Promise.all(['/invoices', '/receipts'].map(async endpoint =>
      (await api(endpoint, { token })).map(item => String(item.id)).sort())), baselineDocuments);
    assert.equal((await captured()).length, baselineMessages);
    await page.getByRole('navigation').getByRole('button', { name: /Reportes/ }).click();
    await page.getByRole('heading', { name: 'Reporte comercial de ventas' }).waitFor();
    const [reportResponse] = await Promise.all([
      page.waitForResponse(r => r.url().includes('/api/sales-orders/report?') && r.request().method() === 'GET'),
      page.getByRole('button', { name: 'Consultar reporte' }).click(),
    ]);
    assert.equal(reportResponse.status(), 200);
    const report = await reportResponse.json();
    assert.ok(report.rows.some(row => row.id === draft.id));
    assert.ok(report.rows.some(row => row.id === concurrent.id));
    assert.ok(report.undatedCount >= 1);
    await page.locator('[aria-label="Ventas confirmadas del período"]').waitFor();
    assert.ok((await page.locator('[aria-label="Ventas confirmadas del período"]').innerText()).includes(String(report.confirmedCount)));
    console.log('QA_HU17_UI PASS report renders live confirmed orders and historic undated count');
    console.log('QA_SALES_STOCK PASS draft=20 ui_confirmation=18 concurrent_confirmation=14 retry=14 unchanged_after_reload=true insufficient=409 missing=404 duplicate_sku_sql=1062 historical_unchanged=true no_document_or_email_side_effect=true');
  }, true);
}

async function verifyInvoiceFromSale(browser, token, attempt, operatorToken, operatorPage) {
  await withDiagnosticPage(browser, 'QA-SALE-INVOICE', async page => {
    const orders = await api('/sales-orders', { token });
    const find = customer => orders.find(order => order.customer === customer);
    const uiOrder = find('Confirmación UI QA');
    const raceOrder = find('Confirmación concurrente QA');
    const draft = find('Stock insuficiente QA');
    const historical = find('Orden histórica QA');
    const path = order => '/invoices/from-sale/' + order.id;
    const customer = (await api('/customers', { token })).find(entry => entry.name === smokeFixtures.updatedCustomer);
    const body = { customerId: customer.id };
    const stock = async () => (await api('/inventory', { token })).find(item => item.sku === smokeFixtures.sku).stock;
    const originalStock = await stock();
    const receiptIds = async () => (await api('/receipts', { token })).map(row => String(row.id)).sort();
    const receiptsBefore = await receiptIds();
    const messagesBefore = (await captured()).length;
    const fromOrder = async order => (await api('/invoices', { token })).filter(row => row.saleOrderId === order.id);
    assert.equal((await attempt(path(uiOrder), undefined, body)).status, 401);
    assert.equal((await attempt(path(uiOrder), operatorToken, body)).status, 403);
    assert.equal((await attempt(path(uiOrder), token, { customerId: 2147483647 })).status, 404);
    assert.equal((await attempt(path(uiOrder), token, { customerId: 1.5 })).status, 400);
    assert.equal((await attempt(path(draft), token, body)).status, 409);
    assert.equal((await attempt(path(historical), token, body)).status, 409);
    assert.equal((await fromOrder(draft)).length, 0);
    assert.equal((await fromOrder(historical)).length, 0);

    const open = name => page.getByRole('navigation').getByRole('button', { name: new RegExp(name) }).click();
    await open('Ventas');
    const row = rowWith(page, uiOrder.customer);
    await row.getByRole('button', { name: 'Emitir factura interna', exact: true }).click();
    await row.getByLabel('Cliente registrado').selectOption(String(customer.id));
    const [issued] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api' + path(uiOrder)) && r.request().method() === 'POST'),
      row.getByRole('button', { name: 'Confirmar emisión interna' }).click(),
    ]);
    assert.equal(issued.status(), 201);
    const invoice = await issued.json();
    assert.deepEqual([invoice.saleOrderId, invoice.customerId, invoice.customerName, invoice.total,
      invoice.status, invoice.paymentStatus], [uiOrder.id, customer.id, customer.name, uiOrder.total, 'Pendiente', 'Pendiente']);
    await row.getByRole('cell', { name: invoice.number, exact: true }).waitFor();
    const replay = await attempt(path(uiOrder), token, body);
    assert.equal(replay.status, 200);
    assert.equal((await replay.json()).id, invoice.id);
    const other = await api('/customers', { method: 'POST', token,
      data: { name: 'Otro cliente factura QA', rut: '5-1', email: 'otro-cliente-factura@example.test' } });
    assert.equal((await attempt(path(uiOrder), token, { customerId: other.id })).status, 409);

    const parallel = await Promise.all(Array.from({ length: 4 }, () =>
      attempt(path(raceOrder), token, { customerId: customer.id, total: 0.01 })));
    assert.deepEqual(parallel.map(item => item.status).sort(), [200, 200, 200, 201]);
    const raced = await Promise.all(parallel.map(item => item.json()));
    assert.ok(raced.every(item => item.id === raced[0].id && item.total === raceOrder.total));
    assert.equal((await fromOrder(raceOrder)).length, 1);

    const protectedDelete = await fetch('http://127.0.0.1:8080/api/invoices/' + invoice.id,
      { method: 'DELETE', headers: { Authorization: 'Bearer ' + token }, signal: AbortSignal.timeout(8_000) });
    assert.equal(protectedDelete.status, 409);
    const protectedUpdate = await fetch('http://127.0.0.1:8090/api/invoices/' + invoice.id,
      { method: 'PUT', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
        body: JSON.stringify({ customerId: other.id, total: 0.01 }), signal: AbortSignal.timeout(8_000) });
    assert.equal(protectedUpdate.status, 409);
    const persisted = await fromOrder(uiOrder);
    assert.deepEqual(persisted.map(item => [item.id, item.customerId, item.total, item.paymentStatus]),
      [[invoice.id, customer.id, invoice.total, 'Pendiente']]);
    assert.equal(await stock(), originalStock);
    assert.deepEqual(await receiptIds(), receiptsBefore);
    assert.equal((await captured()).length, messagesBefore);

    await reloadDiagnosticPage(page);
    await open('Ventas');
    await row.getByRole('cell', { name: invoice.number, exact: true }).waitFor();
    assert.equal(await row.getByRole('button', { name: 'Emitir factura interna', exact: true }).count(), 0);
    await open('Facturas');
    const billingRow = rowWith(page, invoice.number);
    await billingRow.getByRole('cell', { name: customer.name, exact: true }).waitFor();
    await billingRow.getByRole('cell', { name: 'Pendiente', exact: true }).waitFor();
    await billingRow.getByText('Venta #' + uiOrder.id, { exact: true }).waitFor();
    assert.equal(await billingRow.getByRole('button', { name: 'Editar', exact: true }).count(), 0);
    await downloadPdf(page, billingRow, 'factura');
    await operatorPage.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    assert.equal(await operatorPage.getByRole('button', { name: 'Emitir factura interna' }).count(), 0);
    console.log('QA_SALE_INVOICE PASS registered_customer=true sale_amount=true same_invoice_on_four_concurrent_calls=true retained_on_delete=true pending=true stock_unchanged=true no_receipts_or_email=true');
  }, true);
}

async function verifyTotalSaleCancellation(browser, token, attempt, operatorToken) {
  await withDiagnosticPage(browser, 'QA-SALE-CANCEL', async page => {
    const fixture = smokeFixtures;
    const products = await api('/products', { token });
    const sku = fixture.sku;
    const product = products.find(item => item.sku === sku);
    const customer = (await api('/customers', { token })).find(item => item.name === fixture.updatedCustomer);
    const stock = async (key = sku) => (await api('/inventory', { token })).find(item => item.sku === key)?.stock;
    const allOrders = () => api('/sales-orders', { token });
    const getOrder = async id => (await allOrders()).find(item => item.id === id);
    const forSale = async id => (await api('/invoices', { token })).filter(item => item.saleOrderId === id);
    const receiptIds = async () => (await api('/receipts', { token })).map(item => String(item.id)).sort();
    const originalReceipts = await receiptIds();
    const originalMessages = (await captured()).length;
    const confirm = order => attempt('/sales-orders/' + order.id + '/confirm', token);
    const invoice = order => attempt('/invoices/from-sale/' + order.id, token, { customerId: customer.id });
    const cancelPath = order => '/sales-orders/' + order.id + '/cancel';
    const reason = 'Anulación completa QA';
    const body = { reason, confirmed: true };
    const cancel = order => attempt(cancelPath(order), token, body);
    const audit = order => api('/sales-orders/' + order.id + '/cancellation', { token });
    const create = (customerName, quantity, productId = product.id) => api('/sales-orders', {
      method: 'POST', token, data: { customerName, productId, quantity, status: 'Borrador' },
    });
    const sqlInLab = input => {
      assert.equal(process.env.GITHUB_ACTIONS, 'true');
      assert.equal(process.env.COMPOSE_PROJECT_NAME, 'businessflow-documents-ci');
      assert.ok(process.env.MYSQL_ROOT_PASSWORD);
      const executed = spawnSync('docker', ['compose', 'exec', '-T', '-e', 'MYSQL_PWD', 'mysql',
        'mysql', '-h', '127.0.0.1', '-uroot', 'businessflow'], {
        cwd: new URL('../../', import.meta.url),
        env: { ...process.env, MYSQL_PWD: process.env.MYSQL_ROOT_PASSWORD },
        input, encoding: 'utf8', timeout: 15_000,
      });
      assert.ifError(executed.error);
      assert.equal(executed.status, 0, 'Could not adapt synthetic stock fixture');
    };
    const claimInsideLab = order => {
      assert.equal(process.env.GITHUB_ACTIONS, 'true');
      assert.equal(process.env.COMPOSE_PROJECT_NAME, 'businessflow-documents-ci');
      const request = JSON.stringify({ customerId: customer.id });
      const cmd = spawnSync('docker', ['compose', 'exec', '-T', 'backend', 'curl', '-fsS', '--max-time', '5', '-K', '-'], {
        cwd: new URL('../../', import.meta.url),
        input: [
          'url = ' + JSON.stringify('http://127.0.0.1:8085/internal/sales-orders/' + order.id + '/billing-reservation'),
          'header = ' + JSON.stringify('Authorization: Bearer ' + token),
          'header = "Content-Type: application/json"',
          'data = ' + JSON.stringify(request),
        ].join('\n') + '\n', encoding: 'utf8', timeout: 15_000,
      });
      assert.ifError(cmd.error);
      assert.equal(cmd.status, 0, 'The private reservation request failed');
      return JSON.parse(cmd.stdout);
    };

    const baseline = await stock();
    const draft = await create('Borrador para anulación QA', 4);
    assert.equal((await attempt(cancelPath(draft), undefined, body)).status, 401);
    assert.equal((await attempt(cancelPath(draft), operatorToken, body)).status, 403);
    for (const bad of [{ reason, confirmed: false }, { reason, confirmed: 'true' },
      { reason: ' ', confirmed: true }, { reason: 'x'.repeat(256), confirmed: true }]) {
      assert.equal((await attempt(cancelPath(draft), token, bad)).status, 400);
    }
    const draftCancelled = await cancel(draft);
    assert.equal(draftCancelled.status, 200);
    assert.deepEqual([(await audit(draft)).restoredQuantity, await stock()], [0, baseline]);
    const deniedAudit = await fetch('http://127.0.0.1:8090/api/sales-orders/' + draft.id + '/cancellation',
      { headers: { Authorization: 'Bearer ' + operatorToken }, signal: AbortSignal.timeout(8000) });
    assert.equal(deniedAudit.status, 403);
    const beforeGuard = (await allOrders()).find(item => item.customer === 'Confirmada anterior QA');
    assert.equal(beforeGuard.inventoryApplied, true);
    assert.equal(beforeGuard.cancellationEligible, false);
    assert.equal((await cancel(beforeGuard)).status, 409);

    const uiOrder = await create('Anulación por pantalla QA', 2);
    assert.equal((await confirm(uiOrder)).status, 200);
    assert.equal(await stock(), baseline - 2);
    const openSales = () => page.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    await reloadDiagnosticPage(page);
    await openSales();
    const row = rowWith(page, uiOrder.customer);
    await row.getByRole('button', { name: 'Anular venta', exact: true }).click();
    await row.getByLabel('Motivo de anulación').fill(reason);
    const [cancelled] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api' + cancelPath(uiOrder)) && r.request().method() === 'POST'),
      row.getByRole('button', { name: 'Confirmar anulación total' }).click(),
    ]);
    assert.ok(cancelled.ok());
    await row.getByRole('cell', { name: 'Anulada', exact: true }).waitFor();
    await row.getByText('Stock repuesto', { exact: true }).waitFor();
    assert.equal(await stock(), baseline);
    const actualAudit = await audit(uiOrder);
    assert.deepEqual([actualAudit.order.id, actualAudit.reason, actualAudit.actor, actualAudit.restoredQuantity],
      [uiOrder.id, reason, username, 2]);
    assert.ok(actualAudit.cancelledAt.endsWith('Z'));
    assert.equal((await invoice(uiOrder)).status, 409);
    assert.equal((await forSale(uiOrder.id)).length, 0);
    await page.getByRole('navigation').getByRole('button', { name: /Inventario/ }).click();
    await rowWith(page, sku).getByRole('cell', { name: String(baseline), exact: true }).waitFor();
    await reloadDiagnosticPage(page);
    await openSales();
    await row.getByRole('button', { name: 'Ver registro de anulación' }).click();
    await page.locator('aside[aria-label="Registro de anulación"]').getByText('Unidades repuestas: 2').waitFor();
    assert.deepEqual(await audit(uiOrder), actualAudit);

    const repeats = await create('Anulación concurrente QA', 3);
    assert.equal((await confirm(repeats)).status, 200);
    assert.equal(await stock(), baseline - 3);
    const duplicated = await Promise.all(Array.from({ length: 4 }, () => cancel(repeats)));
    assert.deepEqual(duplicated.map(result => result.status), [200, 200, 200, 200]);
    const persistedAudit = await audit(repeats);
    for (const replay of duplicated) assert.deepEqual(await replay.json(), persistedAudit);
    assert.equal(await stock(), baseline);
    assert.equal((await attempt(cancelPath(repeats), token, { reason: 'Distinto', confirmed: true })).status, 409);
    assert.equal((await audit(repeats)).reason, reason);

    const unmapped = products.find(item => item.sku === 'BF-QA-CANCEL-IDENTITY');
    const itemLost = await create('SKU original ausente QA', 1, unmapped.id);
    assert.equal((await confirm(itemLost)).status, 200);
    sqlInLab("UPDATE inventory_item_entity SET sku = 'BF-QA-CANCEL-OLD' WHERE sku = 'BF-QA-CANCEL-IDENTITY';");
    assert.equal((await cancel(itemLost)).status, 404);
    sqlInLab("INSERT INTO inventory_item_entity (name, sku, stock, price) VALUES ('Reemplazo QA', 'BF-QA-CANCEL-IDENTITY', 99, 200);");
    assert.equal((await cancel(itemLost)).status, 409);
    assert.deepEqual([(await getOrder(itemLost.id)).status, await stock('BF-QA-CANCEL-IDENTITY'), await stock('BF-QA-CANCEL-OLD')],
      ['Confirmada', 99, 7]);

    const reserved = await create('Reserva incierta QA', 1);
    assert.equal((await confirm(reserved)).status, 200);
    assert.equal(claimInsideLab(reserved).id, reserved.id);
    assert.equal((await forSale(reserved.id)).length, 0);
    assert.equal((await cancel(reserved)).status, 409);
    assert.equal(await stock(), baseline - 1);
    const claimedInvoice = await invoice(reserved);
    assert.equal(claimedInvoice.status, 201);
    const replayInvoice = await invoice(reserved);
    assert.equal(replayInvoice.status, 200);
    assert.equal((await replayInvoice.json()).id, (await claimedInvoice.json()).id);
    assert.equal((await cancel(reserved)).status, 409);
    assert.equal(await stock(), baseline - 1);

    const racing = await create('Carrera facturar o anular QA', 2);
    assert.equal((await confirm(racing)).status, 200);
    const [raceCancel, raceInvoice] = await Promise.all([cancel(racing), invoice(racing)]);
    if (raceCancel.status === 200) {
      assert.equal(raceInvoice.status, 409);
      assert.equal(await stock(), baseline - 1);
      assert.equal((await forSale(racing.id)).length, 0);
      assert.equal((await audit(racing)).restoredQuantity, 2);
    } else {
      assert.equal(raceCancel.status, 409);
      assert.equal(raceInvoice.status, 201);
      assert.equal(await stock(), baseline - 3);
      assert.equal((await forSale(racing.id)).length, 1);
      assert.equal((await getOrder(racing.id)).status, 'Confirmada');
    }
    assert.deepEqual(await receiptIds(), originalReceipts);
    assert.equal((await captured()).length, originalMessages);
    console.log('QA_SALE_CANCEL PASS draft_zero=true precise_restore=true concurrent_replay=true historical_rejected=true missing_or_replaced_stock_rejected=true cancellation_first=true reservation_without_invoice_blocks_cancellation=true race_winner='
      + (raceCancel.status === 200 ? 'cancellation' : 'invoicing') + ' stock_audit_reload=true no_receipts_or_email=true');
  }, true);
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
    await assertOverdueFilter(page, invoice);
    await nav.getByRole('button', { name: /Facturas/ }).click();
  }
  const dashboardBeforePayment = navigationSmoke ? await api('/dashboard', { token }) : null;
  const invoiceRow = page.getByRole('row').filter({ has: page.getByRole('cell', { name: invoice.number, exact: true }) });
  await invoiceRow.getByRole('button', { name: 'Marcar pagada', exact: true }).click();
  await invoiceRow.getByRole('cell', { name: 'Pagada', exact: true }).waitFor();
  await invoiceRow.getByText('Datos protegidos por pago', { exact: true }).waitFor();
  assert.equal(await invoiceRow.getByRole('button', { name: 'Editar', exact: true }).count(), 0);
  if (navigationSmoke) console.log('QA_PAID_DOCUMENT_UI PASS paid invoice data protected in browser');
  await saveEvidence(page, 'factura-pagada.png');
  if (navigationSmoke) {
    await assertCollections(page, nav, invoice, true);
    const after = await api('/dashboard', { token });
    assert.equal(after.collectedThisMonth, dashboardBeforePayment.collectedThisMonth + invoice.total);
    await nav.getByRole('button', { name: /Resumen/ }).click();
    const card = page.locator('article').filter({ has: page.getByText('Cobrado este mes', { exact: true }) });
    const amountLabel = '$' + after.collectedThisMonth.toLocaleString('es-CL', { maximumFractionDigits: 4 });
    await card.getByText(amountLabel, { exact: true }).waitFor();
    console.log('QA_COLLECTIONS PASS browser payment reconciles with the monthly collected card');
  }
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
  await exactReceiptRow.getByText(/Message-ID: <businessflow-/).waitFor();
  await saveEvidence(page, 'boleta-historial.png');
  const entries = await api('/document-emails/factura/' + invoice.id + '/history', { token });
  assert.equal(entries.length, 1, 'Cancel must not leave a delivery attempt');
  assert.equal(entries[0].state, 'SMTP_ACCEPTED');
  assert.equal(typeof entries[0].startedAt, 'string');
  assert.match(entries[0].attemptId, /^[0-9a-f-]{36}$/);
  assert.ok(entries[0].messageId.startsWith('<businessflow-' + entries[0].attemptId + '@'));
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
  if (navigationSmoke) {
    const recovery = await api('/invoices', { method: 'POST', token,
      data: { customerId: invoice.customerId, total: 1700 } });
    const recoveryBody = { invoiceId: String(recovery.id) };
    assert.equal((await attempt('/receipts', token, recoveryBody)).status, 409);
    assert.equal((await attempt('/receipts', undefined, recoveryBody)).status, 401);
    assert.equal((await attempt('/receipts', operatorToken, recoveryBody)).status, 403);
    await api('/invoices/' + recovery.id + '/payment-status', { method: 'PUT', token,
      data: { paymentStatus: 'Pagada' } });
    for (const bad of [
      { customerId: '999999999' }, { amount: 0 }, { amount: 1701 }, { currency: 'PEN' }
    ]) assert.equal((await attempt('/receipts', token, { ...recoveryBody, ...bad })).status, 409);
    const recoveries = await Promise.all(Array.from({ length: 4 }, () => attempt('/receipts', token, recoveryBody)));
    assert.ok(recoveries.every(r => r.status === 200 || r.status === 201));
    const recovered = await Promise.all(recoveries.map(r => r.json()));
    assert.equal(new Set(recovered.map(r => r.id)).size, 1);
    assert.ok(recovered.every(r => String(r.invoiceId) === String(recovery.id)
        && String(r.customerId) === String(invoice.customerId)
        && r.amount === 1700 && r.currency === 'CLP' && r.status === 'VALIDATED'));
    const recoveredId = recovered[0].id;
    const directMutation = (method, data) => fetch('http://127.0.0.1:8080/api/receipts/' + recoveredId,
       { method, headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
         body: data === undefined ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(8000) });
    assert.equal((await directMutation('PUT', { amount: 99999, customerId: '999' })).status, 409);
    assert.equal((await directMutation('DELETE')).status, 409);
    assert.equal((await api('/receipts', { token })).filter(r => String(r.invoiceId) === String(recovery.id)).length, 1);
    assert.equal((await captured()).length, 2, 'Receipt recovery must never auto-send email');
    // Browser recovery of the original, independently generated automatic receipt.
    await nav.getByRole('button',{ name: /Boletas/ }).click();
    await page.getByRole('combobox', {name:'Factura pagada para recuperar boleta'}).selectOption(String(invoice.id));
    const [manualResponse] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/api/receipts') && r.request().method() === 'POST'),
      page.getByRole('button', { name:'Recuperar boleta', exact:true }).click()
    ]);
    assert.equal(manualResponse.status(),200);
    assert.equal((await manualResponse.json()).id, receipt.id);
    console.log('QA_RECEIPT_CANONICAL PASS unpaid and mismatched requests rejected, one receipt across manual and automatic delivery, immutable, no automatic email, UI recovery');
    await verifyInventoryMovement(browser, token);
    const motionBody = { sku: smokeFixtures.stockSku, type: 'IN', quantity: 2 };
    assert.equal((await attempt('/inventory/movements', undefined, motionBody)).status, 401);
    assert.equal((await attempt('/inventory/movements', operatorToken, motionBody)).status, 403);
    await operatorPage.getByRole('navigation').getByRole('button', { name: /Inventario/ }).click();
    await rowWith(operatorPage, smokeFixtures.stockSku).waitFor();
    assert.equal(await operatorPage.getByRole('button', { name: 'Registrar movimiento' }).count(), 0);
    assert.equal((await api('/inventory', { token })).find(item => item.sku === smokeFixtures.stockSku).stock, 10);
    console.log('QA_INV PASS anonymous 401; operator write 403, read remains available and stock is unchanged');
    await verifySalesOrder(browser, token, attempt, operatorToken);
    await verifySalesStockDeduction(browser, token, attempt, operatorToken, operatorPage);
    await verifyInvoiceFromSale(browser, token, attempt, operatorToken, operatorPage);
    await verifyTotalSaleCancellation(browser, token, attempt, operatorToken);
    // As a USER, verify the new panel against real Billing data, not front-end mock totals.
    await operatorPage.getByRole('navigation').getByRole('button', { name: /Reportes/ }).click();
    await operatorPage.getByRole('heading', { name: 'Reporte de facturas y cobranzas' }).waitFor();
    const reportButton = operatorPage.getByRole('button', { name: 'Consultar facturas y cobros' });
    const [issuedReportResponse] = await Promise.all([
      operatorPage.waitForResponse(r => r.url().includes('/api/invoices/report?') && r.request().method() === 'GET'),
      reportButton.click()
    ]);
    assert.equal(issuedReportResponse.status(), 200);
    const issuedReport = await issuedReportResponse.json();
    assert.ok(issuedReport.totalRows > 0);
    await operatorPage.locator('[aria-label="Total documental del período"]').waitFor();
    assert.ok((await operatorPage.locator('[aria-label="Total documental del período"]').innerText()).includes(String(issuedReport.total.count)));
    await operatorPage.getByRole('combobox', { name: 'Tipo de reporte documental' }).selectOption('Pago');
    const [paidReportResponse] = await Promise.all([
      operatorPage.waitForResponse(r => r.url().includes('/api/invoices/report?') && r.request().method() === 'GET'),
      reportButton.click()
    ]);
    assert.equal(paidReportResponse.status(), 200);
    const paidReport = await paidReportResponse.json();
    assert.ok(paidReport.rows.some(row => row.invoiceId === invoice.id));
    assert.equal(paidReport.total.count, paidReport.byStatus.Pagada.count);
    await operatorPage.locator('[aria-label="Total documental del período"]').waitFor();
    assert.ok((await operatorPage.locator('[aria-label="Total documental del período"]').innerText()).includes('Cobrado'));
    console.log('QA_HU17_DOCUMENT_UI PASS operator consulted issued receipts separately from first registered payments');

    // Individually representable invoice amounts sum to a value a JS Number cannot preserve.
    const precisionCustomer = await api('/customers', {method:'POST', token,
      data:{name:'Cliente precisión documental QA',rut:'7-8',email:'money-qa@example.test'}});
    const beforePrecision = await api('/dashboard', {token});
    const moneyInvoices = [];
    for (const total of ['999999999999999', '0.9999']) {
      const row = await api('/invoices', {method:'POST', token, data:{customerId:precisionCustomer.id,total}});
      assert.equal(row.totalExact,total);
      await api('/invoices/' + row.id + '/payment-status', {method:'PUT',token,data:{paymentStatus:'Pagada'}});
      moneyInvoices.push(row);
    }
    const scaled = value => {
      assert.match(value,/^\d+(\.\d{1,4})?$/);
      const [integer, fraction = ''] = value.split('.');
      return BigInt(integer) * 10000n + BigInt(fraction.padEnd(4,'0'));
    };
    const expectedAggregate = '999999999999999.9999';
    const expectedLabel = '$999.999.999.999.999,9999';
    const afterPrecision = await api('/dashboard',{token});
    assert.equal(scaled(afterPrecision.collectedThisMonthExact),
      scaled(beforePrecision.collectedThisMonthExact) + scaled(expectedAggregate));
    await operatorPage.reload();
    const exactNav = operatorPage.getByRole('navigation');
    const collectedCard = operatorPage.locator('article').filter({has:operatorPage.getByText('Cobrado este mes',{exact:true})});
    const [whole, fraction = ''] = afterPrecision.collectedThisMonthExact.split('.');
    const dashboardLabel = '$' + BigInt(whole).toLocaleString('es-CL') + (fraction ? ',' + fraction : '');
    await collectedCard.getByText(dashboardLabel,{exact:true}).waitFor();
    await exactNav.getByRole('button',{name:/Reportes/}).click();
    const exactCustomer = operatorPage.getByRole('combobox',{name:'Cliente documental'});
    await exactCustomer.selectOption(String(precisionCustomer.id));
    for (const basis of ['Emision','Pago']) {
      await operatorPage.getByRole('combobox',{name:'Tipo de reporte documental'}).selectOption(basis);
      const [response] = await Promise.all([
        operatorPage.waitForResponse(r=>r.url().includes('/api/invoices/report?') && r.request().method()==='GET'),
        operatorPage.getByRole('button',{name:'Consultar facturas y cobros'}).click()
      ]);
      assert.equal(response.status(),200);
      const report = await response.json();
      assert.equal(report.total.knownAmountExact,expectedAggregate);
      assert.equal(report.total.count,2);
      await retry(async () => (await operatorPage.locator('[aria-label="Total documental del período"]').innerText()).includes(expectedLabel), 'Exact aggregate not rendered');
      await rowWith(operatorPage,moneyInvoices[0].number).getByText('$999.999.999.999.999',{exact:true}).waitFor();
      await rowWith(operatorPage,moneyInvoices[1].number).getByText('$0,9999',{exact:true}).waitFor();
    }
    await saveEvidence(operatorPage,'reporte-monto-exacto.png');
    const low = moneyInvoices[1];
    const receiptPrecision = await retry(async()=> (await api('/receipts',{token})).find(r=>String(r.invoiceId)===String(low.id)),
      'Precise payment receipt did not arrive');
    assert.equal(receiptPrecision.amountExact,'0.9999');
    for (const [path, label] of [
      ['/invoices/'+moneyInvoices[0].id+'/pdf','999.999.999.999.999'],
      ['/invoices/'+low.id+'/pdf','0,9999'], ['/receipts/'+receiptPrecision.id+'/pdf','0,9999']
    ]) {
      const response = await fetch('http://127.0.0.1:8090/api'+path,{headers:{Authorization:'Bearer '+operatorToken},
        signal:AbortSignal.timeout(8000)});
      assert.equal(response.status,200);
      const extracted = spawnSync('pdftotext',['-','-'],{input:Buffer.from(await response.arrayBuffer()),encoding:'utf8'});
      assert.ifError(extracted.error);
      assert.equal(extracted.status,0);
      assert.ok(extracted.stdout.includes(label),'Exact decimal absent from PDF: '+label);
    }
    assert.equal((await captured()).length,2,'Precision test must not send mail');
    console.log('QA_MONEY_REPORT_UI PASS exact aggregate, issuance/payment rows, dashboard and PDF amounts');

    // Real browser creation using a Chilean decimal comma: no JS Number conversion.
    await page.reload();
    const adminNav = page.getByRole('navigation');
    await adminNav.getByRole('button',{name:/Facturas/}).click();
    const maxForm = page.locator('form').filter({has:page.getByRole('heading',{name:'Emitir factura'})});
    await maxForm.locator('select').selectOption(String(precisionCustomer.id));
    await maxForm.getByPlaceholder('Total',{exact:true}).fill('999999999999999,9999');
    const [maxResponse] = await Promise.all([
      page.waitForResponse(r=>r.url().endsWith('/api/invoices') && r.request().method()==='POST'),
      maxForm.getByRole('button',{name:'Emitir factura',exact:true}).click()
    ]);
    assert.equal(maxResponse.status(),201);
    const maxInvoice = await maxResponse.json();
    assert.equal(maxInvoice.totalExact,expectedAggregate);
    const maxRow = rowWith(page,maxInvoice.number);
    await maxRow.getByText(expectedLabel,{exact:true}).waitFor();
    await maxRow.getByRole('button',{name:'Marcar pagada',exact:true}).click();
    await maxRow.getByRole('cell',{name:'Pagada',exact:true}).waitFor();
    const maxReceipt = await retry(async()=> (await api('/receipts',{token})).find(r=>String(r.invoiceId)===String(maxInvoice.id)),
      'Full-domain RabbitMQ receipt did not arrive');
    assert.equal(maxReceipt.amountExact,expectedAggregate);
    await adminNav.getByRole('button',{name:/Boletas/}).click();
    await page.getByPlaceholder('Buscar boleta por ID, factura o cliente').fill(String(maxInvoice.id));
    await rowWith(page,maxReceipt.id).getByText('999.999.999.999.999,9999 CLP',{exact:true}).waitFor();
    for (const path of ['/invoices/'+maxInvoice.id+'/pdf','/receipts/'+maxReceipt.id+'/pdf']) {
      const response = await fetch('http://127.0.0.1:8090/api'+path,{headers:{Authorization:'Bearer '+operatorToken},
        signal:AbortSignal.timeout(8000)});
      assert.equal(response.status,200);
      const extracted = spawnSync('pdftotext',['-','-'],{input:Buffer.from(await response.arrayBuffer()),encoding:'utf8'});
      assert.ifError(extracted.error);
      assert.equal(extracted.status,0);
      assert.ok(extracted.stdout.includes('999.999.999.999.999,9999'));
    }
    const recoveredMax = await api('/receipts',{method:'POST',token,data:{invoiceId:String(maxInvoice.id),amount:expectedAggregate}});
    assert.equal(recoveredMax.id,maxReceipt.id);
    assert.equal(recoveredMax.amountExact,expectedAggregate);
    assert.equal((await captured()).length,2,'No auto-email for full-domain receipt');
    console.log('QA_RECEIPT_DECIMAL_UI PASS browser decimal comma, maximum exact invoice and RabbitMQ receipt, PDFs and recovery');



    await operatorPage.getByRole('navigation').getByRole('button', { name: /Ventas/ }).click();
    await operatorPage.getByRole('heading', { name: 'Órdenes de venta' }).waitFor();
    assert.equal(await operatorPage.getByRole('button', { name: 'Crear nueva orden' }).count(), 0);
  }
} finally {
  if (browser) await browser.close();
  vite.kill();
}
