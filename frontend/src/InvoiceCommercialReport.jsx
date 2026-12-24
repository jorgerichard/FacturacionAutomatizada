import { useRef, useState } from 'react';

const categories = ['Todos', 'Pagada', 'Pendiente', 'Vencida', 'Sin vencimiento válido'];
function amount(value) {
  return value == null ? 'No disponible' : '$' + Number(value).toLocaleString('es-CL', { maximumFractionDigits: 4 });
}
export default function InvoiceCommercialReport({ customers, fetchWithAuth, initialFilters }) {
  const [filters, setFilters] = useState(() => ({ ...initialFilters(), basis: 'Emision' }));
  const [report, setReport] = useState(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const revision = useRef(0);

  function change(next) {
    revision.current++;
    setFilters({ ...filters, ...next });
    setReport(null);
    setError('');
    setLoading(false);
  }

  async function load(page = 0, selected = filters) {
    const id = ++revision.current;
    setLoading(true);
    setReport(null);
    setError('');
    try {
      const query = new URLSearchParams({ from: selected.from, to: selected.to, customerId: String(selected.customerId),
        basis: selected.basis, status: selected.status, page: String(page) });
      const response = await fetchWithAuth('/api/invoices/report?' + query.toString());
      if (id !== revision.current) return;
      if (!response?.ok) {
        const body = await response?.json().catch(() => null);
        setError(body?.message || 'Reporte de facturas y cobranzas no disponible.');
        return;
      }
      const data = await response.json();
      if (id === revision.current) setReport(data);
    } catch {
      if (id === revision.current) setError('Reporte de facturas y cobranzas no disponible.');
    } finally {
      if (id === revision.current) setLoading(false);
    }
  }

  const showStatus = filters.basis === 'Emision' ? categories : ['Todos', 'Pagada'];
  return (
    <section aria-label="Reporte de facturas y cobranzas" style={{ marginTop: '1rem', background: '#111827',
      border: '1px solid rgba(148,163,184,.2)', padding: '1rem', borderRadius: '16px' }}>
      <h2 style={{ color: '#f8fafc' }}>Reporte de facturas y cobranzas</h2>
      <p>Consulta documentos internos por emisión o cobros por fecha del primer pago registrado (hora de Chile).
        No sumes ambos resultados: corresponden a perspectivas de los mismos documentos.</p>
      <form onSubmit={event => { event.preventDefault(); load(); }} style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap', alignItems: 'end' }}>
        <label>Fecha de <select aria-label="Tipo de reporte documental" value={filters.basis}
          onChange={e => change({ basis: e.target.value, status: 'Todos' })}>
          <option value="Emision">Emisión factura</option><option value="Pago">Pago registrado</option>
        </select></label>
        <label>Desde <input aria-label="Desde documentos" type="date" required value={filters.from} onChange={e => change({ from: e.target.value })} /></label>
        <label>Hasta <input aria-label="Hasta documentos" type="date" required value={filters.to} onChange={e => change({ to: e.target.value })} /></label>
        <label>Cliente <select aria-label="Cliente documental" value={filters.customerId} onChange={e => change({ customerId: e.target.value })}>
          <option value="0">Todos</option>{customers.map(c => <option key={c.id} value={c.id}>{c.name} ({c.rut})</option>)}
        </select></label>
        <label>Estado <select aria-label="Estado documental" value={filters.status} onChange={e => change({ status: e.target.value })}>
          {showStatus.map(state => <option key={state}>{state}</option>)}
        </select></label>
        <button type="submit" disabled={loading}>Consultar facturas y cobros</button>
      </form>
      {loading && <p>Consultando documentos registrados...</p>}
      {error && <p role="alert">{error}</p>}
      {report && <>
        <p>Período: {report.from} al {report.to} · Estados actuales al {report.asOf}</p>
        <p aria-label="Total documental del período">{report.basis === 'Pago' ? 'Cobrado (primer pago)' : 'Facturado interno (importe actual)'}:
          {' '}{report.total.count} · {amount(report.total.knownAmount)}
          {report.total.invalidAmountCount > 0 && ' (parcial: ' + report.total.invalidAmountCount + ' montos inválidos)'}</p>
        {report.basis === 'Emision' && categories.slice(1).map(state => {
          const total = report.byStatus[state];
          return <p key={state}>{state}: {total.count} · {amount(total.knownAmount)}
            {total.invalidAmountCount ? ' (parcial: ' + total.invalidAmountCount + ' montos inválidos)' : ''}</p>;
        })}
        <p>Sin fecha verificable para el cliente seleccionado (excluidos, cualquier estado aplicable y período): {report.undatedCount}</p>
        <p>{report.basis === 'Pago' ? 'Solo facturas que siguen pagadas, con el importe registrado en su primer evento de pago.' :
          'Estado de cobranza y monto vigentes al momento de consultar. Un vencimiento hoy no está vencido.'}
          {' '}No es una reconstrucción contable de cierres históricos ni un reporte tributario del SII.</p>
        {report.rows.length ? <div style={{ overflowX: 'auto' }}><table style={{ width: '100%', textAlign: 'left' }}>
          <thead><tr><th>Factura</th><th>Cliente</th><th>Fecha {report.basis === 'Pago' ? 'pago' : 'emisión'}</th>
            {report.basis === 'Emision' && <th>Vencimiento</th>}<th>Estado</th><th>Importe</th></tr></thead>
          <tbody>{report.rows.map(row => <tr key={row.invoiceId}><td>{row.number}</td><td>{row.customerName || 'Sin cliente registrado'}</td>
            <td>{new Date(row.date).toLocaleString('es-CL', { timeZone: 'America/Santiago' })}</td>
            {report.basis === 'Emision' && <td>{row.dueDate || 'Sin fecha'}</td>}<td>{row.collectionStatus}</td>
            <td>{amount(row.amount)}</td></tr>)}</tbody>
        </table></div> : <p>No hay documentos con fecha registrada para estos filtros.</p>}
        <p>Página {report.page + 1} · {report.totalRows} registros</p>
        <button type="button" disabled={report.page === 0 || loading} onClick={() => load(report.page - 1, report)}>Anterior documentos</button>
        <button type="button" disabled={(report.page + 1) * report.pageSize >= report.totalRows || loading} onClick={() => load(report.page + 1, report)}>Siguiente documentos</button>
      </>}
    </section>
  );
}
