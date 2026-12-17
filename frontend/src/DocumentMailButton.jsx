import { useEffect, useRef, useState } from 'react';
import { confirmDocumentMail, prepareDocumentMail } from './documentMail';

export default function DocumentMailButton({ fetchWithAuth, kind, id }) {
  const [preview, setPreview] = useState(null);
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState('');
  const modal = useRef(null);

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
    } catch (error) {
      setFeedback(`${error.message} Si hubo un fallo de correo, verifica el estado antes de reenviar.`);
    } finally {
      setPreview(null);
      setBusy(false);
    }
  }

  return (
    <div>
      <button type="button" disabled={busy} onClick={prepare}
        style={{ border: '1px solid #c7d2fe', borderRadius: '8px', padding: '0.55rem 0.75rem', background: '#eef2ff', color: '#312e81', fontWeight: 600, whiteSpace: 'nowrap' }}>
        {busy && !preview ? 'Verificando…' : 'Enviar por correo'}
      </button>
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
