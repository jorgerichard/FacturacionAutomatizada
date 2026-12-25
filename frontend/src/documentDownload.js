export async function downloadBusinessPdf(fetchWithAuth, kind, id) {
  const resource = kind === 'factura' ? 'invoices' : 'receipts';
  const response = await fetchWithAuth(`/api/${resource}/${encodeURIComponent(id)}/pdf`, {
    headers: { Accept: 'application/pdf' },
  });

  if (!response.ok) {
    return { ok: false, status: response.status };
  }
  const contentType = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
  if (contentType !== 'application/pdf') {
    return { ok: false };
  }
  const blob = await response.blob();
  if (!blob.size) {
    return { ok: false };
  }

  const disposition = response.headers.get('Content-Disposition') || '';
  const filename = disposition.match(/filename="?([a-zA-Z0-9_-]+\.pdf)"?/i)?.[1]
    || `${kind}-${String(id).replace(/[^a-zA-Z0-9_-]/g, '_')}.pdf`;
  const blobUrl = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = blobUrl;
  link.download = filename;
  document.body.appendChild(link);
  try {
    link.click();
  } finally {
    link.remove();
    // Allow the browser to start reading the Blob before dropping the reference.
    setTimeout(() => URL.revokeObjectURL(blobUrl), 30000);
  }
  return { ok: true };
}
