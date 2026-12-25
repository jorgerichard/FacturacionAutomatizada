# Recuperación de boleta interna desde el pago registrado

La auditoría identificó que POST /api/receipts aceptaba cualquier cliente, monto, moneda e identificador enviados por el cliente HTTP, incluso con una factura pendiente. PUT y DELETE permitían modificar/eliminar documentos emitidos, incluidos los generados automáticamente.

## Corrección
- Billing ofrece una consulta de solo lectura del registro del pago, únicamente si la factura sigue Pagada y el snapshot registrado coincide con ella. Datos históricos sin evento o incoherentes: 409, sin corrección automática.
- Receipts usa ese snapshot para recuperar la boleta mediante la misma identidad determinista que el consumidor RabbitMQ. La solicitud manual solo elige la factura. Si proporciona cliente/importe/moneda incompatibles, retorna 409; nunca utiliza valores de identidad, fechas, notas o estado enviados por el navegador.
- Retorna 201 si se recuperó un registro faltante y 200 por recuperación repetida. La clave primaria impide duplicidad; si pierde una carrera, únicamente devuelve la boleta existente cuando todos los datos coinciden. No requiere esperar RabbitMQ para una recuperación válida.
- Boletas emitidas e históricas son de solo lectura; modificaciones y eliminaciones devuelven 409; ausentes 404. No se altera el legado. Una boleta histórica de generación manual con identidad distinta y la misma referencia canónica de factura bloquea nuevas emisiones/recuperaciones; no se considera equivalente ni se elimina. Referencias históricas con formatos alternativos requieren conciliación previa.
- Sin correo automático; el envío de PDF existente permanece explícito. No es DTE SII, devolución ni nota de crédito. Las boletas internas no acreditan emisión tributaria.
- En el navegador, el administrador solo elige una factura pagada con historial. Operadores conservan lectura, no recuperación.
- Para registros históricos duplicados o incompatibles, hace falta una conciliación separada; no se inventan estados ni se corrigen datos reales.

## Pruebas
Validación de Billing, API H2 y MySQL/navegador: 401/403, pendiente 409, cliente/importe/moneda incorrectos, retry manual/automático concurrente, un único ID, bloqueo de PUT/DELETE y continuidad del PDF/correo. Validar GitHub Actions del SHA publicado antes de declarar aprobado.
