# Migración monetaria, etapa 1: Billing V7

## Alcance y motivación
- `billing_db.billing_invoices.total`: DOUBLE → DECIMAL(19,4), permite NULL para conservar históricos incompletos.
- `billing_db.billing_payment_receipt_outbox.total`: DOUBLE → DECIMAL(19,4), NOT NULL.
- Entidades, consultas, reportes, comparación de pago y DTO de Billing usan BigDecimal. Las proyecciones de texto exacto continúan por compatibilidad con BFF, frontend y PDF.
- No se altera el esquema de Receipt ni el catálogo. La barrera de ida y vuelta DOUBLE sigue vigente en entradas/pagos hasta migrar Receipt y verificar el contrato RabbitMQ. No se habilitan importes que el servicio de boletas legado aún no pueda representar.

## Prevalidación y operación
V7 es una migración Java de Flyway para MySQL. Lee ambos conjuntos existentes y compara el decimal canónico del DOUBLE con el CAST a DECIMAL(19,4) propuesto. Rechaza valores fuera de rango, exceso de decimales, no finitos e incompatibilidades antes de emitir cualquier ALTER. Conserva nulos permitidos y valores históricos exactamente representables (incluido cero, sin autorizar pago de cero). No recupera la intención original de un DOUBLE ya redondeado, no cambia folios/IDs, fechas ni estado de documentos.

MySQL ejecuta DDL con commit implícito; no se promete una reversión transaccional de ambos ALTER. Antes de una futura ejecución sobre datos reales: detener todas las instancias antiguas de Billing/escritores, obtener respaldo lógico consistente y prueba de restauración, ejecutar prevalidación en copia, reconciliar manualmente incompatibilidades, mantener una ventana sin escritores y comprobar Flyway + columnas y relaciones. Ante fallo después del primer ALTER, detener despliegue y usar el respaldo/plan de recuperación; no hacer repair/alter manual a ciegas. No ejecutar esta migración en una base real desde una prueba automatizada.

## Evidencia exigida
`BillingDecimalMigrationMySqlTest` solamente en CI aislada: crea dos esquemas independientes V6. Uno con 24.5678, nulo, cero, importe grande, pago y fechas históricos; aplica V7 y verifica valores, IDs, estado, timestamp y precisión física. El otro con un monto histórico 0.00001 en outbox; V7 debe fallar y AMBAS columnas seguir DOUBLE. El stack desechable de QA comprueba en paralelo las columnas físicas DECIMAL(19,4), flujo factura/pago/boleta, reportes exactos, PDF y carga.

Marcadores: QA_BILLING_DECIMAL_MIGRATION, QA_BILLING_DECIMAL_RUNTIME, QA_MONEY_REPORT_API/UI. Ninguna conexión real a SII ni a datos locales.
