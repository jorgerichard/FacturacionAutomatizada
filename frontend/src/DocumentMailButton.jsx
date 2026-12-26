import { useEffect, useRef, useState } from 'react';
import { confirmDocumentMail, prepareDocumentMail, readDocumentMailHistory } from './documentMail';

export default function DocumentMailButton({ fetchWithAuth, kind, id, canSend }) {
  const [preview, setPreview] = useState(null);
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState('');
  const modal = useRef(null);
  const [history, setHistory] = useState(null);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [historyError, setHistoryError] = useState('');

  async function showHistory() {
    setHistory(null);
    setHistoryError('');
    setHistoryLoading(true);
    try {
      setHistory(await readDocumentMailHistory(fetchWithAuth, kind, id));
    } catch (error) {
      setHistoryError(error.message);
    } finally {
      setHistoryLoading(false);
    }
  }

  const labels = {
    STARTED: 'Intento sin resultado registrado',
    SMTP_ACCEPTED: 'Aceptado por el servidor de correo',
    SMTP_UNCONFIRMED: 'El servidor no confirmó el envío',
    PROVIDER_ACCEPTED: 'Reconciliado: proveedor confirmó aceptación (no entrega)',
    PROVIDER_NOT_ACCEPTED: 'Reconciliado: proveedor confirmó no aceptación',
  };

  useEffect(() => {
    const dialog = modal.current;
    if (preview && !dialog.open) dialog.showModal();
    if (!preview && dialog.open) dialog.close();
  }, [preview]);

  async function prepare() {
    setBusy(true);
    setFeedback('');
    try {
      setPreview(await prepareDocumentMail(fetchWithAuth, kind, id));
    } catch (error) {
      setFeedback(error.message);
    } finally {
      setBusy(false);
    }
  }

  async function send() {
    if (!preview || busy) return;
    setBusy(true);
    try {
      await confirmDocumentMail(fetchWithAuth, preview.previewId);
      setFeedback('El servidor de correo aceptó el envío.');
      setHistory(null);
    } catch (error) {
      setFeedback(`${error.message} Si hubo un fallo de correo, verifica el estado antes de reenviar.`);
    } finally {
      setPreview(null);
      setBusy(false);
    }
  }

  return (
    <div>
      {canSend && <button type="button" disabled={busy} onClick={prepare}
        style={{ border: '1px solid #c7d2fe', borderRadius: '8px', padding: '0.55rem 0.75rem', background: '#eef2ff', color: '#312e81', fontWeight: 600, whiteSpace: 'nowrap' }}>
        {busy && !preview ? 'Verificando…' : 'Enviar por correo'}
      </button>}
      <button type="button" disabled={busy || historyLoading} onClick={showHistory}>
        {historyLoading ? 'Cargando historial…' : 'Ver historial de correo'}
      </button>
      {historyError && <p role="alert">{historyError}</p>}
      {history && <section aria-label="Historial de correo">
        <p>La aceptación del servidor no confirma la entrega al destinatario.</p>
        {history.some((entry) => ['STARTED', 'SMTP_UNCONFIRMED'].includes(entry.state) && !entry.resolution) && <p role="alert">Hay un intento sin confirmación verificable. No se permite reenviar este documento hasta registrar una reconciliación con evidencia.</p>}
        {history.length === 0 ? <p>No hay intentos registrados.</p> :
          <ul>{history.map((entry, index) => (
            <li key={entry.attemptId || `${entry.startedAt}-${index}`}>
              {new Date(entry.reconciledAt || entry.finishedAt || entry.startedAt).toLocaleString('es-CL')} · {labels[entry.resolution || entry.state] || 'Estado desconocido'}
              {entry.attemptId && <div style={{ fontSize: '0.78rem', overflowWrap: 'anywhere' }}>ID de intento: {entry.attemptId}</div>}
              {entry.messageId && <div style={{ fontSize: '0.78rem', overflowWrap: 'anywhere' }}>Message-ID: {entry.messageId}</div>}
            </li>
          ))}</ul>}
      </section>}
      {feedback && <p role="status" style={{ color: '#334155', margin: '0.4rem 0 0', fontSize: '0.82rem' }}>{feedback}</p>}
      <dialog ref={modal} aria-label="Confirmar envío de documento"
        onCancel={(event) => { event.preventDefault(); if (!busy) setPreview(null); }}
        style={{ width: 'min(410px, 90vw)', padding: '1.25rem', borderRadius: '12px', border: '1px solid #cbd5e1', color: '#0f172a' }}>
        {preview && (
          <>
            <h2 style={{ marginTop: 0, fontSize: '1.25rem' }}>Confirmar envío por correo</h2>
            <p style={{ overflowWrap: 'anywhere' }}>Para: <strong>{preview.recipient}</strong></p>
            <p style={{ overflowWrap: 'anywhere' }}>Adjunto: <strong>{preview.filename}</strong></p>
            <p>Verifica el destinatario antes de enviar el documento interno.</p>
            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '0.7rem', flexWrap: 'wrap' }}>
              <button autoFocus type="button" disabled={busy} onClick={() => setPreview(null)}>Cancelar</button>
              <button type="button" disabled={busy} onClick={send}
                style={{ background: '#1e40af', color: '#fff', border: 0, borderRadius: '6px', padding: '0.55rem' }}>
                {busy ? 'Enviando…' : 'Confirmar envío'}
              </button>
            </div>
          </>
        )}
      </dialog>
    </div>
  );
}
