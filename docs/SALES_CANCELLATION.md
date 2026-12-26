# Anulación total de ventas y coherencia con Facturación

El flujo es interno. No cancela ni altera facturas, boletas o documentos tributarios; no usa correo, Kafka ni RabbitMQ para anular.
Un administrador registra el motivo y confirma explícitamente desde Ventas. El registro de anulación conserva la orden, el
actor autenticado, la fecha UTC, el SKU/registro original si aplica y las unidades efectivamente repuestas.
El motivo no debe contener datos personales. La lectura del registro está restringida a administradores.

## Reglas

- Borrador: se anula sin reponer stock. No se crea un movimiento ficticio.
- Una venta confirmada nueva sin intento de facturación puede anularse. La orden, la auditoría y la reposición se guardan en una sola
  transacción MySQL. Se repone únicamente el mismo registro de Inventario que descontó la venta, con SKU exacto. Si falta el original,
  hay dos SKU iguales o el saldo no es válido, la transacción no cambia nada.
- Reintentar con el mismo motivo devuelve el registro previamente guardado. Un motivo distinto no sobreescribe la auditoría.
- Las ventas confirmadas que existían antes de esta migración quedan fuera del flujo de anulación, aunque algunas tengan descuento
  registrado: podrían tener facturas creadas con la versión anterior. No se rellena ni se infiere un estado histórico.
- No existe reversa parcial, reposición manual disparada por eventos ni liberación automática.

## Emisión y anulación simultáneas

Billing comprueba que el usuario esté autorizado, que el importe confirmado sea exacto para Facturación y que el cliente exista.
Antes de crear una factura, reserva la orden para ese cliente en la base de Ventas. La reserva y la anulación bloquean la misma
fila de la orden. Si gana la anulación, esta ya no es facturable. Si gana la reserva, la orden no se puede anular en este flujo,
aunque un fallo posterior impida confirmar si la factura se creó.

Nunca se libera automáticamente una reserva tras un timeout: podría existir una factura. Reintentar con el mismo cliente
recupera la reserva y la misma factura, o completa la emisión si no se había guardado. Cambiar de cliente queda bloqueado.
Si la emisión sigue sin resolverse, corresponde revisar las bases y reconciliar manualmente; este cambio no habilita
borrar una factura vinculada ni liberar reservas por interfaz. La coherencia depende de que **todos** los escritores se ajusten
al protocolo de reserva.

## Preparación para un despliegue futuro

Probar respaldo/migración en staging con datos autorizados. No mezclar versiones antiguas de Billing o del backend de Ventas
sobre las mismas bases mientras se habilita esta función; detener escritores antiguos, migrar y arrancar versiones compatibles
antes de permitir nuevas emisiones/anulaciones. La proyección privada anterior se retira, pero las instancias antiguas en paralelo
podrían seguir contestando por sus propias rutas y no deben permanecer activas. No se ha desplegado en ningún entorno real.
