async function readResult(response) {
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    throw new Error(data?.message || 'No se pudo completar la solicitud de correo.');
  }
  return data;
}

export async function prepareDocumentMail(fetchWithAuth, kind, id) {
  const response = await fetchWithAuth(
    `/api/document-emails/${encodeURIComponent(kind)}/${encodeURIComponent(id)}/preview`, { method: 'POST' },
  );
  const preview = await readResult(response);
  if (!preview?.previewId || !preview?.recipient || !preview?.filename) {
    throw new Error('No se pudo validar el destinatario y el documento.');
  }
  return preview;
}

export async function confirmDocumentMail(fetchWithAuth, previewId) {
  const response = await fetchWithAuth('/api/document-emails/send', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ previewId }),
  });
  const result = await readResult(response);
  if (result?.status !== 'SMTP_ACCEPTED') {
    throw new Error('No se pudo confirmar la aceptación del correo.');
  }
  return result;
}

export async function readDocumentMailHistory(fetchWithAuth, kind, id) {
  const response = await fetchWithAuth(
    `/api/document-emails/${encodeURIComponent(kind)}/${encodeURIComponent(id)}/history`,
  );
  const result = await readResult(response);
  if (!Array.isArray(result)) throw new Error('No se pudo consultar el historial de correo.');
  return result;
}
