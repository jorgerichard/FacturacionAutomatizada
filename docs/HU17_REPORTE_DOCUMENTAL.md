# HU17 — Reporte documental y cobranzas (facturas internas)

Complementa el reporte de ventas ya verificado. No es un informe tributario ni una reconstrucción histórica del saldo.

- `billing_db.V6` incorpora `issued_at DATETIME(6) NULL` e índice temporal por cliente. La emisión de facturas directas y desde venta guarda UTC en la misma transacción de asignación de folio. Las filas históricas conservan NULL: ni vencimiento, identificador ni fecha de pago son sustitutos de fecha de emisión.
- `GET /api/invoices/report?from=AAAA-MM-DD&to=AAAA-MM-DD&customerId=0&basis=Emision|Pago&status=Todos&page=0` vía BFF/Gateway; USER y ADMIN de lectura, anónimo rechazado.
- Intervalo inclusivo en America/Santiago. Emisión: monto y estado de cobranza actuales de los documentos internos emitidos en el intervalo; estado calculado con vencimiento estricto, hoy no vencido; sin fecha válida se distingue. Pago: primer evento de pago de las facturas que siguen Pagada, con importe/cliente capturado por evento. No sumar pagos con emisión, ventas ni boletas: son perspectivas distintas. No se pretende restaurar saldos históricos ni validar DTE SII.
- Registro sin fecha verificable se cuenta aparte para el cliente (sin filtrar por estado de emisión); no se agrega al intervalo. Montos inválidos se devuelven null y el subtotal de montos conocidos se etiqueta parcial. No se atribuyen pagos sin evento.
- Lectura REPEATABLE_READ; orden estable por fecha/ID; página de 100; máximo 20.000 candidatos antes de filtrar estados para evitar carga sin límite hasta que la deuda histórica tenga tipo DATE e índices apropiados. Si se supera, pide acotar intervalo/cliente. Es un límite de consulta, no un límite de facturación.
- Cantidades monetarias en Billing siguen en DOUBLE histórico; se suman los valores Java con BigDecimal, pendiente migración monetaria DECIMAL de extremo a extremo.
- QA sintético: `QA_HU17_DOCUMENTS` y `QA_HU17_DOCUMENT_UI`. Junto con la prueba de ventas, verificar permisos, rango UTC/Chile, sin doble conteo, monto incompleto y vista real. No ejecutar migración de datos reales sin respaldo/preflight.
