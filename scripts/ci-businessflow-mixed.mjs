import assert from 'node:assert/strict';
import { appendFile, mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { performance } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';

// Synthetic BFF on the local GitHub Actions runner only. No external target.
assert.equal(process.env.GITHUB_ACTIONS, 'true');
const origin = 'http://127.0.0.1:8090';
const output = process.env.BUSINESSFLOW_LOAD_REPORT;
const username = process.env.BUSINESSFLOW_SEED_ADMIN_USERNAME;
const password = process.env.BUSINESSFLOW_SEED_ADMIN_PASSWORD;
assert.match(username ?? '', /@example\.test$/);
assert.ok(password && output);
const targetRps = 40;
const durationSeconds = 120;
const workerCap = 16;
const timeoutMs = 15_000;
let token;

async function request(path, method = 'GET', payload) {
  const headers = token ? { Authorization: 'Bearer ' + token } : {};
  if (payload !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(origin + path, {
    method, headers, body: payload === undefined ? undefined : JSON.stringify(payload),
    signal: AbortSignal.timeout(timeoutMs),
  });
  return { status: response.status, type: response.headers.get('content-type') ?? '',
    bytes: Buffer.from(await response.arrayBuffer()) };
}

function json(result) {
  return JSON.parse(result.bytes.toString('utf8'));
}

async function checked(path, expected = 200, method = 'GET', payload) {
  const result = await request(path, method, payload);
  assert.equal(result.status, expected, method + ' ' + path);
  return json(result);
}

assert.equal((await checked('/api/document-emails/availability')).enabled, false);
({ token } = await checked('/api/auth/login', 200, 'POST', { username, password }));
const fixedInvoice = (await checked('/api/invoices'))[0];
const customerId = fixedInvoice.customerId;
assert.ok(Number(customerId) > 0 && Number(fixedInvoice.id) > 0);

const pending = [];
for (let i = 0; i < 500; i += 5) {
  const created = await Promise.all(Array.from({ length: 5 }, (_, j) =>
    checked('/api/invoices', 201, 'POST', { customerId, total: 13000 + i + j })));
  for (const invoice of created) {
    assert.ok(Number(invoice.id) > 0 && invoice.paymentStatus === 'Pendiente');
    pending.push(invoice.id);
  }
}
const baseline = (await checked('/api/invoices')).length;
assert.ok(baseline >= 500);
let cursor = 0;
const issued = new Set();
const paid = new Set();
const seenPayments = new Set();

const types = ['Listado', 'Descarga PDF', 'Emisión', 'Registro de pago'];
const totals = types.map(operation => ({ operation, planned: 0, launched: 0, skipped: 0, successes: [], errors: {} }));
let peak = 0;

async function perform(kind, slot) {
  const start = performance.now();
  const stats = totals[kind];
  stats.launched++;
  try {
    let r;
    if (kind === 0) {
      r = await request('/api/invoices');
      if (r.status !== 200) throw new Error('HTTP_' + r.status);
      const body = json(r);
      if (!Array.isArray(body) || body.length < baseline) throw new Error('INVALID_LIST');
    } else if (kind === 1) {
      r = await request('/api/invoices/' + fixedInvoice.id + '/pdf');
      if (r.status !== 200) throw new Error('HTTP_' + r.status);
      if (!r.type.startsWith('application/pdf') || r.bytes.subarray(0, 5).toString() !== '%PDF-') {
        throw new Error('INVALID_PDF');
      }
    } else if (kind === 2) {
      r = await request('/api/invoices', 'POST', { customerId, total: 16000 + slot });
      if (r.status !== 201) throw new Error('HTTP_' + r.status);
      const row = json(r);
      if (!(Number(row.id) > 0) || row.paymentStatus !== 'Pendiente' || issued.has(row.id)) {
        throw new Error('INVALID_INVOICE');
      }
      issued.add(row.id);
      pending.push(row.id);
    } else {
      const id = pending[cursor++];
      if (!id || seenPayments.has(id)) throw new Error('INVALID_FIXTURE');
      seenPayments.add(id);
      r = await request('/api/invoices/' + id + '/payment-status', 'PUT', { paymentStatus: 'Pagada' });
      if (r.status !== 200) throw new Error('HTTP_' + r.status);
      const row = json(r);
      if (String(row.id) !== String(id) || row.paymentStatus !== 'Pagada') throw new Error('INVALID_PAYMENT');
      paid.add(id);
    }
    stats.successes.push(performance.now() - start);
  } catch (error) {
    // Do not retry any writes or infer whether a timed-out write committed.
    const code = error.name === 'TimeoutError' ? 'TIMEOUT'
      : /^(HTTP_\d+|INVALID_[A-Z_]+)$/.test(error.message) ? error.message : 'REQUEST_ERROR';
    stats.errors[code] = (stats.errors[code] ?? 0) + 1;
  }
}

const running = new Set();
const spacing = 1000 / targetRps;
const slots = targetRps * durationSeconds;
const start = performance.now();
for (let i = 0; i < slots; i++) {
  const due = start + i * spacing;
  const delay = due - performance.now();
  if (delay > 0) await sleep(delay);
  const phase = i % 20;
  const kind = phase === 19 ? 3 : phase === 9 ? 2 : phase % 4 === 3 ? 1 : 0;
  totals[kind].planned++;
  if (running.size >= workerCap || performance.now() - due >= spacing) {
    totals[kind].skipped++;
    continue;
  }
  const work = perform(kind, i);
  running.add(work);
  peak = Math.max(peak, running.size);
  work.finally(() => running.delete(work));
}
await Promise.all(running);
const measuredSeconds = (performance.now() - start) / 1000;

function exactReceiptCounts(receipts) {
  const counts = new Map();
  for (const receipt of receipts) {
    const id = String(receipt.invoiceId);
    counts.set(id, (counts.get(id) ?? 0) + 1);
  }
  return counts;
}

let counts = new Map();
const deadline = Date.now() + 45_000;
do {
  counts = exactReceiptCounts(await checked('/api/receipts'));
  if ([...paid].every(id => (counts.get(String(id)) ?? 0) >= 1)) break;
  await sleep(1500);
} while (Date.now() < deadline);
const missing = [...paid].filter(id => !counts.get(String(id))).length;
const duplicate = [...paid].filter(id => (counts.get(String(id)) ?? 0) > 1).length;
const receiptForNewUnpaid = [...issued].filter(id => !seenPayments.has(id) && counts.has(String(id))).length;
const report = {
  baselineInvoices: baseline, targetRps, durationSeconds, elapsedSeconds: +measuredSeconds.toFixed(3),
  peakInFlight: peak, timeoutMs, generatorAndAppShareRunner: true,
  integrity: { confirmedPaid: paid.size, missingReceipts: missing, duplicateReceipts: duplicate, receiptForNewUnpaid },
  operations: totals.map(({ successes, ...stats }) => {
    successes.sort((a, b) => a - b);
    const at = p => successes.length ? +successes[Math.ceil(successes.length * p) - 1].toFixed(1) : null;
    return { ...stats, ok: successes.length, p50Ms: at(.5), p95Ms: at(.95), p99Ms: at(.99) };
  }),
};
console.log('MIXED_WRITE_RESULT ' + JSON.stringify(report));
await mkdir(output, { recursive: true });
await writeFile(join(output, 'carga-mixta.json'), JSON.stringify(report, null, 2) + '\n');
const summary = '## Carga mixta con escritura (laboratorio)\n\n'
  + 'Ambos procesos comparten el runner. Correo desactivado. '
  + 'Base inicial: ' + baseline + ' facturas. Pico: ' + peak + ' solicitudes en curso.\n\n'
  + '| Operación | Previstas | Enviadas | Correctas | Omitidas | p95 ms |\n'
  + '|---|---:|---:|---:|---:|---:|\n'
  + report.operations.map(o => '| ' + [o.operation, o.planned, o.launched, o.ok, o.skipped, o.p95Ms ?? '—']
      .join(' | ') + ' |').join('\n') + '\n\n'
  + 'Pagos confirmados: ' + paid.size + '; boletas faltantes: ' + missing
  + '; duplicadas: ' + duplicate + '; asociadas a nuevas facturas impagas: ' + receiptForNewUnpaid + '.\n';
await writeFile(join(output, 'carga-mixta.md'), summary);
if (process.env.GITHUB_STEP_SUMMARY) await appendFile(process.env.GITHUB_STEP_SUMMARY, '\n' + summary);
assert.ok(paid.size > 0, 'No payment completed');
assert.equal(missing + duplicate + receiptForNewUnpaid, 0, 'Receipt integrity regressed');
