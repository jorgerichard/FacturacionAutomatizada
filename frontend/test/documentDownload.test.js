import assert from 'node:assert/strict';
import { test } from 'node:test';
import { downloadBusinessPdf } from '../src/documentDownload.js';

test('downloads an authenticated receipt PDF using the safe server filename', async (t) => {
  const calls = [];
  const anchor = {
    click() { calls.push(['click', this.href, this.download]); },
    remove() { calls.push(['remove']); },
  };
  t.mock.method(URL, 'createObjectURL', (blob) => {
    assert.equal(blob.type, 'application/pdf');
    assert.ok(blob.size > 0);
    return 'blob:test';
  });
  t.mock.method(URL, 'revokeObjectURL', (url) => calls.push(['revoke', url]));
  t.mock.method(globalThis, 'setTimeout', (handler) => handler());
  globalThis.document = {
    createElement(tag) {
      assert.equal(tag, 'a');
      return anchor;
    },
    body: { appendChild(link) { assert.equal(link, anchor); } },
  };
  t.after(() => { delete globalThis.document; });

  const result = await downloadBusinessPdf(async (path, options) => {
    assert.equal(path, '/api/receipts/receipt-43/pdf');
    assert.equal(options.headers.Accept, 'application/pdf');
    return new Response('%PDF-1.4 example', { headers: {
      'Content-Type': 'application/pdf',
      'Content-Disposition': 'attachment; filename="boleta-receipt-43.pdf"',
    } });
  }, 'boleta', 'receipt-43');
  assert.deepEqual(result, { ok: true });
  assert.deepEqual(calls, [['click', 'blob:test', 'boleta-receipt-43.pdf'], ['remove'], ['revoke', 'blob:test']]);
});

test('does not download errors or text pretending to be a PDF', async () => {
  const notFound = await downloadBusinessPdf(async () => new Response(null, { status: 404 }), 'factura', 42);
  assert.deepEqual(notFound, { ok: false, status: 404 });
  const text = await downloadBusinessPdf(async () => new Response('<html>login</html>'), 'factura', 42);
  assert.deepEqual(text, { ok: false });
  const empty = await downloadBusinessPdf(async () =>
    new Response(null, { headers: { 'Content-Type': 'application/pdf' } }), 'factura', 42);
  assert.deepEqual(empty, { ok: false });
});
