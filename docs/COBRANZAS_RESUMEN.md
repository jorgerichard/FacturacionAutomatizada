# Resumen y Cobranzas

**Cobrado este mes** es un indicador operativo de facturas internas que siguen en estado
`Pagada`. Usa el importe y la fecha capturados por Facturación en el primer registro
explícito del pago. No mide ventas emitidas, transferencias conciliadas ni movimientos
bancarios. El mes es el calendario de `America/Santiago` (inicio inclusivo, fin exclusivo).

- Un reintento no genera otro registro. Si se corrige una factura a Pendiente se excluye
  del total; si se vuelve a marcar Pagada se usa el registro inicial, no se infiere un
  nuevo cobro. No es un libro de pagos parciales ni de devoluciones.
- Las facturas antiguas que tienen registro de pago sí pueden contar. Las pagadas sin
  una fecha registrada se contabilizan por separado; no se reconstruye la fecha desde
  el vencimiento, la boleta ni el envío. El importe histórico del registro no cambia
  si se modifica el total de la factura.
- Si Facturación no responde, el resumen indica «No disponible», distinto de cero.
- Las impagas están vencidas solo si la fecha válida es anterior al día de Chile.
  Una fecha faltante o inválida se clasifica aparte. Una factura que vence hoy sigue pendiente.
- La migración V5 solo agrega un índice a la fecha del registro; no reescribe facturas
  ni activa nuevas entregas externas.
