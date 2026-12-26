import assert from 'node:assert/strict';
import { test } from 'node:test';
import { confirmDocumentMail, prepareDocumentMail } from '../src/documentMail.js';

test('loads the preview and sends only its confirmation ID, never a recipient', async () => {
  const response = (data, status = 200) => Response.json(data, { status });
  const calls = [];
  const fetcher = async (path, options) => {
    calls.push([path, options]);
    return path.endsWith('/preview')
      ? response({ previewId: 'safe-preview', recipient: 'cliente@example.test', filename: 'boleta-42.pdf' })
      : response({ status: 'SMTP_ACCEPTED' }, 202);
  };
  const preview = await prepareDocumentMail(fetcher, 'boleta', 42);
  assert.equal(preview.recipient, 'cliente@example.test');
  assert.equal(calls[0][0], '/api/document-emails/boleta/42/preview');
  assert.equal(calls[0][1].method, 'POST');
  assert.equal(calls.length, 1);
  assert.deepEqual(await confirmDocumentMail(fetcher, preview.previewId), { status: 'SMTP_ACCEPTED' });
  assert.equal(calls[1][0], '/api/document-emails/send');
  assert.deepEqual(JSON.parse(calls[1][1].body), { previewId: 'safe-preview' });
});

test('a stale confirmation does not retry automatically', async () => {
  let attempts = 0;
  await assert.rejects(() => confirmDocumentMail(async () => {
    attempts++;
    return Response.json({ message: 'Confirmación vencida o ya utilizada' }, { status: 409 });
  }, 'old-preview'), /Confirmación vencida/);
  assert.equal(attempts, 1);
});
