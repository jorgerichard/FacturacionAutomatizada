# HU17 — etapa 1: reporte de ventas confirmadas

El esquema previo no guardaba fecha de confirmación en la venta; el outbox Kafka es opcional, no sirve como fuente completa. V14 agrega confirmed_at nullable, UTC con microsegundos, capturado en la misma transacción que descuenta stock. Las repeticiones no modifican la fecha; las históricas permanecen NULL. No estimar fecha por número, vencimiento ni factura.

GET /api/sales-orders/report (BFF/Gateway) filtros from/to inclusivos en America/Santiago, customerId canónico (0 todos, prospectos incluidos), status Todos/Confirmada/Anulada, paginación 100 y totales de todo el intervalo. Excluye borradores y registros sin stock confirmado; separa anulaciones según estado actual, no representa cierre contable histórico. Cuenta sin fecha verificable fuera del total. Montos DECIMAL, consultas en una transacción de lectura consistente, no suman documentos/pagos a la venta. USER/ADMIN lectura, no mutaciones. UI Reportes.

Pruebas QA_HU17_SALES/QA_HU17_UI: intervalo Chile, cliente, anulación, registros históricos sin fecha excluidos, totales por ventas únicas y navegación. Pendientes reporte de documentos con fecha de emisión autoritativa, cobros por fecha de pago, saldos y criterios HU17 completos, revisión local/Jira. No merge/main/despliegue.
