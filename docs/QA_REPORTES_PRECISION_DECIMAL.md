# QA: precisión de importes en reportes y documentos

## Problema y solución

La suma de dos importes válidos por separado (999999999999999 y 0.9999) puede dar 999999999999999.9999, que un Number de JavaScript redondea a 1000000000000000. La protección de entrada no impide este caso.

Billing conserva sus campos numéricos anteriores y proporciona proyecciones decimales de texto sin notación científica: `amountExact`, `knownAmountExact`, `collectedThisMonthExact` y `totalExact`. Receipt expone `amountExact`. El reporte del BFF reenvía el JSON sin parsear y la tarjeta de cobros construye BigDecimal desde texto exacto. React formatea el texto directamente, sin Number; un dato exacto ausente no se presenta como cero. Los PDF prefieren el campo exacto del servicio; mantienen compatibilidad con contratos históricos que solo tenían un número.

## Criterios de aceptación

- Reportes de emisión y primer pago en Gateway y BFF: total exacto 999999999999999.9999, dos filas, subgrupo Pagada, sin cambiar filtros, estado o fechas.
- Navegador: total $999.999.999.999.999,9999, filas precisas, panel Cobrado este mes reconciliado con el importe previo más ambos pagos.
- PDF individual de factura y boleta: valores recuperados del servicio preservados (999.999.999.999.999 / 0,9999); no documento agregado nuevo ni envío automático de correo.
- Importes nulos o no disponibles permanecen explícitos; los campos numéricos anteriores siguen existiendo para consumidores existentes.
- CI usa datos sintéticos, no SII.

`frontend/src/exactMoney.test.mjs`, `scripts/ci-master-data.py` (QA_MONEY_REPORT_API) y `frontend/e2e/payment-documents.mjs` (QA_MONEY_REPORT_UI) cubren el caso. La migración de columnas DOUBLE a DECIMAL y la revisión equivalente de reportes de ventas/cotizaciones siguen pendientes; no se reescribe historial.
