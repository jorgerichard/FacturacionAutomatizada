# Ensayo coordinado de respaldo y restauración DECIMAL

Este procedimiento automatizado **no es un despliegue**. Se ejecuta exclusivamente en GitHub-hosted Actions, en la rama feature/payment-receipt-flow, usando cuatro proyectos Docker independientes, redes internas, volúmenes nuevos y datos sintéticos. Sin puertos publicados, correo real ni SII. Los respaldos temporales no se publican.

| Etapa | Backend | Auth | Customer | Billing | Receipt |
|---|---:|---:|---:|---:|---:|
| Base 1d1f72e | V14 | V1 | V2 | V6 | V1 |
| Candidato a708ec7 | V15 | V1 | V2 | V7 | V2 |

1. Base: crear cliente, producto con cuatro decimales, inventario, cotización, venta confirmada, factura pagada y boleta automática, factura pendiente y registros legados nulos. Comprobar relaciones y stock 18.
2. Detener todos los servicios escritores. Verificar etiquetas/red/volumen del MySQL desechable. Capturar volcado lógico de los cinco esquemas con mysqldump, verificar SHA-256, documentar huellas de todas las tablas de aplicación sin mostrar filas. Flyway se verifica por versiones separadamente.
3. Restaurar en otro volumen y arrancar la versión candidata. Comparar los datos antes/después: solo se normalizan los seis campos monetarios a DECIMAL(19,4) para comparación; los tests individuales previamente validados comprueban rechazo de históricos incompatibles. Las otras columnas, filas y relaciones deben permanecer iguales.
4. Probar transacción candidata máxima: catálogo, cotización, venta, facturación, cobro y boleta. Rechazar overflow, comprobar un descuento de stock y no duplicar factura/boleta. Conciliar suma del reporte. Respaldo nuevo con escritores detenidos.
5. Restaurar el respaldo nuevo en tercer volumen, iniciar versión candidata, comprobar todas las huellas de datos y verificar importe máximo y relación completa por API.
6. Recuperar el respaldo original en cuarto volumen con las versiones antiguas. Verificar todas las huellas, relaciones y stock original; la transacción posterior al corte no existe en ese respaldo.

Marcadores exigidos: QA_DECIMAL_RESTORE BASELINE, UPGRADE, CANDIDATE_WRITE, POSTUPGRADE y ROLLBACK PASS.

## Antes del cambio real
- Identificar el entorno y commits reales, inventariar bases/volúmenes; no tocar main ni producción durante el ensayo.
- Bloquear tráfico de escritura, drenar y conciliar outbox, detener todos los escritores. Respaldar base, historial de correos (H2 BFF), broker y demás persistencia pertinente; este ensayo cubre las **cinco bases MySQL**, no el historial H2 ni recuperación completa Kafka/RabbitMQ.
- Cifrar y restringir respaldos reales, almacenar fuera del volumen a migrar, verificar checksum y restauración. Ejecutar preflight estricto para los seis campos; no redondear, corregir o reparar Flyway automáticamente.
- Migrar coordinadamente y validar disponibilidad, saldos, facturas, boletas, inventario, reporte y eventos. Mantener escritores deshabilitados hasta aceptar el cambio.
- MySQL DDL tiene commits implícitos: si un ALTER falla, investigar sobre copia, conservar evidencia y restaurar el respaldo verificado, no volver a ejecutar a ciegas. Nunca arrancar binarios antiguos contra el esquema nuevo.
- Restaurar una copia anterior **pierde las operaciones posteriores al respaldo**. Si se abrió escritura en la versión nueva, detener y reconciliar/reproducir cambios autorizadamente antes de cualquier reversión; no realizar rollback automático con datos reales.

La aprobación se establece solo después de los resultados reales del workflow.
