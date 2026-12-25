# QA: primera barrera de precisión monetaria

## Alcance

Ventas/cotizaciones trabajan con DECIMAL(19,4), pero Billing (factura y outbox) y Receipt aún almacenan DOUBLE. Esta etapa no altera columnas, no reescribe documentos históricos y no aplica impuestos ni reglas de redondeo fiscal.

- Facturación recibe BigDecimal desde JSON, incluso cuando BFF intermedia y cuando el navegador envía el texto original.
- Solo admite montos positivos de hasta cuatro decimales reales (ceros finales no cuentan), dentro de DECIMAL(19,4), y cuyo valor sobreviva exactamente la conversión de ida y vuelta al DOUBLE legado (representación decimal canónica de Java).
- Alta/edición rechazan con HTTP 400 antes de persistir. Emisión desde venta rechaza antes de reservar si el monto no es representable. Una factura histórica pendiente con monto fuera del dominio no puede registrar su primer pago.
- La recuperación manual de boletas valida exactamente cualquier importe suministrado, no redondea ni sobrescribe el importe del pago registrado. La recuperación de un pago histórico incompatible queda bloqueada.
- La interfaz evita convertir el importe de entrada a Number antes de enviarlo; muestra hasta cuatro decimales en facturas.
- La representación DOUBLE sigue siendo aproximada en almacenamiento y no constituye una migración a DECIMAL; todavía se requiere auditoría y migración controlada, incluyendo consumidores del evento, reportes y formatos.

## Criterios y pruebas

| Caso | Resultado exigido |
|---|---|
| 24.5678 y 0.0001 | Conservación exacta decimal |
| 0.00001, 1250.50000000000001, 900719925474099.1234 | Rechazo sin redondeo |
| 0, negativo, fuera del dominio | Rechazo sin persistencia |
| JSON numérico crudo o texto decimal por BFF y Gateway | Mismo criterio |
| Edición no representable | Factura original intacta |
| Pago válido de 24.5678 | Factura, outbox y boleta coinciden, una sola boleta |
| Recuperación con monto casi igual pero distinto | 409, sin duplicado |
| Factura histórica pendiente con 0.00001 | Sin nuevo pago ni evento |

`MoneyPrecisionTest`, pruebas HTTP de Receipt y `scripts/ci-master-data.py` (marcador QA_MONEY_PRECISION) cubren estos criterios en datos sintéticos. No se ejecuta sobre producción.

## Próxima etapa: migración

Antes de sustituir DOUBLE por DECIMAL en Billing, Receipt y los precios de catálogo: inspeccionar esquemas e inventario de valores en una copia aislada; identificar nulos, montos fuera de rango, exceso de decimales e incoherencias factura/outbox/boleta; documentar la conciliación (sin inventar valores); realizar copia/ensayo de restauración; migrar entidades, eventos, reportes y contratos por etapas. No redondear silenciosamente un documento histórico ni asumir que un DOUBLE ya almacenado conserva el valor originalmente ingresado.
