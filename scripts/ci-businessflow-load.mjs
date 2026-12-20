import assert from 'node:assert/strict';
import { appendFile, mkdir, writeFile } from 'node:fs/promises';
import http from 'node:http';
import { availableParallelism, totalmem } from 'node:os';
import { join } from 'node:path';
import { performance } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';

// This workload is only for the synthetic BusinessFlow Compose stack in CI.
// No target argument, no external endpoints, no email operations.
assert.equal(process.env.GITHUB_ACTIONS, 'true', 'Run from the isolated GitHub Actions job');
const base = 'http://127.0.0.1:8090';
const resultDir = process.env.BUSINESSFLOW_LOAD_REPORT;
const username = process.env.BUSINESSFLOW_SEED_ADMIN_USERNAME;
const password = process.env.BUSINESSFLOW_SEED_ADMIN_PASSWORD;
assert.match(username ?? '', /@example\.test$/);
assert.ok(password && resultDir);
const timeoutMs = 20_000;

const login = await fetch(base + '/api/auth/login', {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ username, password }), signal: AbortSignal.timeout(10_000),
});
assert.equal(login.status, 200, 'Synthetic login failed');
const { token } = await login.json();
assert.ok(token);
const authorization = 'Bearer ' + token;
const invoices = await fetch(base + '/api/invoices', { headers: { Authorization: authorization },
  signal: AbortSignal.timeout(10_000) });
assert.equal(invoices.status, 200);
const invoice = (await invoices.json())[0];
const invoiceId = String(invoice?.id);
assert.ok(Number(invoice?.customerId) > 0, 'Missing synthetic customer');
assert.match(invoiceId, /^\d+$/, 'Missing synthetic invoice');

const endpoints = [
  { operation: 'Listado de facturas', path: '/api/invoices', contentType: 'application/json' },
  { operation: 'PDF de factura', path: '/api/invoices/' + invoiceId + '/pdf', contentType: 'application/pdf' },
];

function sample(endpoint, agent) {
  return new Promise(resolve => {
    const start = performance.now();
    let finished = false;
    const finish = code => {
      if (finished) return;
      finished = true;
      resolve({ code, elapsedMs: performance.now() - start });
    };
    const signal = AbortSignal.timeout(timeoutMs);
    const req = http.get(base + endpoint.path, {
      agent, signal, headers: { Authorization: authorization },
    }, res => {
      let prefix = Buffer.alloc(0);
      res.on('data', data => {
        if (prefix.length < 5) prefix = Buffer.concat([prefix, data.subarray(0, 5 - prefix.length)]);
      });
      res.on('end', () => {
        if (res.statusCode !== 200) return finish(String(res.statusCode));
        if (String(res.headers['content-type']).split(';')[0] !== endpoint.contentType) return finish('INVALID_TYPE');
        if (endpoint.contentType === 'application/pdf' && !prefix.equals(Buffer.from('%PDF-'))) {
          return finish('INVALID_PDF');
        }
        finish('200');
      });
      res.on('error', error => finish(signal.aborted ? 'TIMEOUT' : (error.code || 'ERROR')));
      res.on('aborted', () => finish(signal.aborted ? 'TIMEOUT' : 'INCOMPLETE'));
    });
    req.on('error', error => finish(signal.aborted ? 'TIMEOUT' : (error.code || 'ERROR')));
  });
}

function percentile(sorted, q) {
  return sorted.length ? Math.round(sorted[Math.ceil(sorted.length * q) - 1]) : null;
}

async function burst(endpoint, concurrency) {
  const agent = new http.Agent({ keepAlive: true, maxSockets: concurrency });
  const start = performance.now();
  try {
    const requests = await Promise.all(Array.from({ length: concurrency }, () => sample(endpoint, agent)));
    const seconds = (performance.now() - start) / 1000;
    const statuses = {};
    for (const r of requests) statuses[r.code] = (statuses[r.code] ?? 0) + 1;
    const okMs = requests.filter(x => x.code === '200').map(x => x.elapsedMs).sort((a, b) => a - b);
    return {
      operation: endpoint.operation, concurrency, ok: okMs.length, errors: concurrency - okMs.length, statuses,
      p50Ms: percentile(okMs, .5), p95Ms: percentile(okMs, .95), p99Ms: percentile(okMs, .99),
      maxOkMs: percentile(okMs, 1), successfulPerSecond: +(okMs.length / seconds).toFixed(1),
      elapsedSeconds: +seconds.toFixed(3),
    };
  } finally {
    agent.destroy();
  }
}

// Seed after the original burst scenarios so their baseline remains comparable.
async function seedInvoices(customerId) {
  const seeded = 100;
  for (let i = 0; i < seeded; i += 5) {
    await Promise.all(Array.from({ length: 5 }, (_, j) => fetch(base + '/api/invoices', {
      method: 'POST', headers: { Authorization: authorization, 'Content-Type': 'application/json' },
      body: JSON.stringify({ customerId, total: 12500 + i + j }), signal: AbortSignal.timeout(10_000),
    }).then(async res => {
      assert.equal(res.status, 201, 'Synthetic invoice seed failed');
      await res.arrayBuffer();
    })));
  }
  const response = await fetch(base + '/api/invoices', { headers: { Authorization: authorization },
    signal: AbortSignal.timeout(10_000) });
  assert.equal(response.status, 200);
  const refreshed = await response.json();
  assert.ok(refreshed.length >= seeded, 'Synthetic invoices not visible');
  return refreshed.length;
}

async function sustainedMix() {
  const targetRps = 30;
  const durationSeconds = 60;
  const maxInFlight = 50;
  const spacing = 1000 / targetRps;
  const planned = durationSeconds * targetRps;
  const agent = new http.Agent({ keepAlive: true, maxSockets: maxInFlight });
  const inFlight = new Set();
  const results = [[], []];
  const dropped = [0, 0];
  let peakInFlight = 0;
  const start = performance.now();
  try {
    for (let i = 0; i < planned; i++) {
      const when = start + i * spacing;
      const delay = when - performance.now();
      if (delay > 0) await sleep(delay);
      const type = i % 5 === 4 ? 1 : 0;
      // Drop missed slots rather than releasing accumulated work as a burst.
      if (inFlight.size >= maxInFlight || performance.now() - when >= spacing) {
        dropped[type]++;
        continue;
      }
      const pending = sample(endpoints[type], agent).then(result => {
        results[type].push(result);
      });
      inFlight.add(pending);
      peakInFlight = Math.max(inFlight.size, peakInFlight);
      pending.finally(() => inFlight.delete(pending));
    }
    await Promise.all(inFlight);
  } finally {
    agent.destroy();
  }
  return {
    targetRps, durationSeconds, peakInFlight,
    elapsedSeconds: +((performance.now() - start) / 1000).toFixed(3),
    operations: results.map((samples, type) => {
      const valid = samples.filter(x => x.code === '200').map(x => x.elapsedMs).sort((a, b) => a - b);
      const statuses = {};
      for (const x of samples) statuses[x.code] = (statuses[x.code] ?? 0) + 1;
      return { operation: endpoints[type].operation, scheduled: samples.length + dropped[type],
        sent: samples.length, ok: valid.length, errors: samples.length - valid.length, dropped: dropped[type],
        statuses, p50Ms: percentile(valid, .5), p95Ms: percentile(valid, .95), p99Ms: percentile(valid, .99) };
    }),
  };
}

const results = [];
for (const endpoint of endpoints) {
  const warmup = await burst(endpoint, 8);
  assert.equal(warmup.ok, 8, 'Warmup did not return valid responses: ' + JSON.stringify(warmup.statuses));
  for (const size of [100, 500]) {
    await sleep(2000);
    const result = await burst(endpoint, size);
    results.push(result);
    console.log('LOAD_RESULT ' + JSON.stringify(result));
  }
}

const mail = await fetch(base + '/api/document-emails/availability', { signal: AbortSignal.timeout(8000) });
assert.equal(mail.status, 200);
assert.equal((await mail.json()).enabled, false, 'Load testing requires email disabled');
const invoiceCount = await seedInvoices(Number(invoice.customerId));
for (const endpoint of endpoints) {
  const warmup = await burst(endpoint, 8);
  assert.equal(warmup.ok, 8, 'Mixed workload warmup failed');
}
const steady = { invoiceCount, ...(await sustainedMix()) };
console.log('STEADY_RESULT ' + JSON.stringify(steady));

const host = { logicalCPUs: availableParallelism(), memoryGiB: +(totalmem() / 2 ** 30).toFixed(1) };
const report = '# BusinessFlow: concurrencia en laboratorio\n\n'
  + 'Ráfagas de una solicitud por cliente, seguidas de una medición sostenida independiente. '
  + 'El generador y Docker Compose comparten el runner (' + host.logicalCPUs + ' CPU lógicas, '
  + host.memoryGiB + ' GiB de RAM visibles). Base sintética pequeña, correo apagado. '
  + 'Las latencias solo consideran respuestas válidas; las respuestas fallidas se informan aparte. '
  + 'Esos resultados no dimensionan producción.\n\n'
  + '| Operación | Concurrentes | Éxitos | Errores | p50 ms | p95 ms | p99 ms | Éxitos/s |\n'
  + '|---|---:|---:|---:|---:|---:|---:|---:|\n'
  + results.map(x => '| ' + [x.operation, x.concurrency, x.ok, x.errors, x.p50Ms ?? '—',
    x.p95Ms ?? '—', x.p99Ms ?? '—', x.successfulPerSecond].join(' | ') + ' |').join('\n') + '\n'
  + '\n## Carga sostenida mixta\n\n'
  + steady.targetRps + ' solicitudes/s objetivo durante ' + steady.durationSeconds
  + ' s (80 % listados, 20 % PDF), con ' + steady.invoiceCount + ' facturas ficticias y un pico de '
  + steady.peakInFlight + ' peticiones en curso. Los turnos omitidos no se lanzan al servicio.\n\n'
  + '| Operación | Programadas | Enviadas | Correctas | Errores | Omitidas | p95 ms |\n'
  + '|---|---:|---:|---:|---:|---:|---:|\n'
  + steady.operations.map(x => '| ' + [x.operation, x.scheduled, x.sent, x.ok, x.errors, x.dropped,
    x.p95Ms ?? '—'].join(' | ') + ' |').join('\n') + '\n';
await mkdir(resultDir, { recursive: true });
await writeFile(join(resultDir, 'results.json'), JSON.stringify({ host, timeoutMs, results, steady }, null, 2) + '\n');
await writeFile(join(resultDir, 'resultados.md'), report);
if (process.env.GITHUB_STEP_SUMMARY) await appendFile(process.env.GITHUB_STEP_SUMMARY, report);
