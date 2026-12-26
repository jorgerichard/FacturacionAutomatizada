# Integridad de documentos con historial de pago

## Hallazgo de auditoría (25-12-2026)
Antes de este cambio, una factura directa pagada podía editar cliente, importe y vencimiento o eliminarse. La boleta y el outbox conservaban el cliente, folio e importe originales. Además, actualizar datos o estado documental sin el bloqueo de pago permitía escrituras concurrentes incoherentes.

## Regla y alcance
- Los cambios de datos (cliente, total, vencimiento), eliminación y cambio de estado documental adquieren el mismo bloqueo pesimista de fila que la confirmación del pago.
- Una factura con estado Pagada **o** con registro de pago existente se protege con HTTP 409; la protección no se pierde al marcar pendiente. Las facturas vinculadas a ventas mantienen su protección anterior.
- Se conserva el flujo previamente aprobado de corrección de estado de pago cuando existe registro: Pendiente → Pagada reutiliza el registro original y no emite una segunda boleta. No constituye devolución, reversa bancaria ni anulación tributaria.
- Si se intenta reabrir una factura histórica pagada sin respaldo, o marcar pagada una factura cuyo cliente, nombre, número o importe no coincide con el registro, se rechaza con 409 y requiere conciliación explícita. No se modifica ni inventa el histórico.
- La interfaz muestra el estado de protección, oculta la edición y devuelve al usuario el motivo del conflicto. La API es la autoridad. El campo adicional paymentRegistered señala presencia del registro, no que la factura siga pagada ni que el SII la acepte.
- No hay migración, emisión SII, cambio de datos reales ni despliegue. La existencia del registro depende de conservar la tabla outbox de pagos como historial; no debe purgarse sin una migración de auditoría.

## Evidencias programadas
- Pruebas unitarias: datos de factura pagada/reclasificada, pago histórico, snapshot incompatible.
- MySQL sintético: rechazo de edición, eliminación y estado documental, reintentos, carrera pago/edición, conciliación factura/outbox; controles positivos para factura pendiente.
- Navegador: factura pagada sin botón Editar y con advertencia; regresión del flujo de boleta, PDF y correo.
- CI: verificar el SHA publicado, no tomar ejecuciones anteriores como evidencia del cambio.
