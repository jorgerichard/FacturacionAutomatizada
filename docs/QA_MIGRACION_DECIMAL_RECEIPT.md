# Migración monetaria, etapa 2: Receipt V2

La etapa 1 (Billing V7) ya cambió factura y outbox a DECIMAL(19,4). V2 cambia `receipt_db.receipt_entity.amount` de DOUBLE a DECIMAL(19,4) NOT NULL con prevalidación MySQL. Escanea el valor anterior y el CAST propuesto, bloquea fuera de rango o pérdida de decimales antes del ALTER; conserva los documentos e identificadores existentes. No reinterpreta importes históricos.

## Contrato y coordinación
- Billing y Receipt usan BigDecimal exacto. Se elimina la restricción temporal de ida y vuelta DOUBLE; los importes nuevos deben ser positivos, máximo 999999999999999.9999 y hasta cuatro decimales sin redondeo.
- Billing publica `total` como número JSON y `totalExact` como texto; Receipt decodifica números fraccionarios de RabbitMQ usando BigDecimal y rechaza un evento si ambos campos discrepan. Mensajes antiguos sin texto se leen como decimal del JSON que realmente llegó; no reconstruye un valor anterior no conservado. Boleta generada y recuperación manual comparan numéricamente y preservan su identidad.
- BFF preserva los JSON de facturas/boletas completos sin pasar por Double; UI transmite texto decimal (punto o coma) y PDF usa proyecciones exactas.
- Despliegue coordinado requerido: detener productores y consumidores antiguos, revisar cola/outbox, respaldo consistente y ensayo de restauración en copia, prevalidar ambos esquemas, reconciliar incompatibilidades y desplegar ambos servicios juntos. No permitir que una versión antigua de Receipt procese montos ya ampliados. DDL MySQL no se revierte como transacción; no ejecutar reparación automática de históricos.

## QA sintético
- V1→V2 sobre dos esquemas aislados: conserva boletas, importes exactos, fecha/estado/clientes; histórico inexacto bloquea DDL.
- End-to-end máximo DECIMAL(19,4): 999999999999999.9999 creado por API y por pantalla con coma decimal, pago→RabbitMQ→boleta automática. Coincidencia MySQL de las tres columnas, respuesta numérica y textual, recuperación idempotente, PDF de factura/boleta y ningún correo automático; importe fuera de rango rechazado.
- Regresión de reportes y carga. Marcadores QA_RECEIPT_DECIMAL_MIGRATION, QA_RECEIPT_DECIMAL_RUNTIME y QA_RECEIPT_DECIMAL_UI. Catálogo/inventario y otros reportes comerciales todavía requieren su propia migración/auditoría. No se prueban DTE reales.

Los resultados se obtienen solo de GitHub Actions y bases desechables; no se aplica a la BD local o producción.
