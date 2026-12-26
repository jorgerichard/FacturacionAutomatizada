# Control de envío manual de documentos internos

El envío requiere autorización ADMIN, vista previa de 2 minutos y confirmación explícita; no se modifican las reglas de destinatario ni la activación de SMTP.

## Confirmaciones simultáneas y recuperación
- La vista previa registra la revisión del historial (cantidad de intentos inmutables). Una intervención posterior invalida esa revisión.
- H2 incorpora una tabla `document_mail_pending` con unicidad por tipo de documento e ID. El bloqueo y el intento STARTED se confirman en una misma transacción **antes** de invocar SMTP. Dos confirmaciones separadas sobre la misma revisión no pueden generar dos envíos.
- La transición STARTED a SMTP_ACCEPTED o SMTP_UNCONFIRMED y la liberación del bloqueo se realizan en una transacción. Un nuevo envío manual después de un intento cerrado requiere generar y confirmar una nueva vista previa.
- Si el servicio se interrumpe entre el registro y la confirmación SMTP, STARTED y el bloqueo permanecen. También se detectan los STARTED históricos sin bloqueo. En ambos casos, se devuelve HTTP 409 y el historial permanece disponible para investigar; no se presume que SMTP haya entregado o rechazado el mensaje.
- No se borra historial ni se libera automáticamente un intento ambiguo por tiempo. Antes de habilitar correo externo con esta versión, falta establecer una reconciliación administrativa y auditada con el proveedor para los intentos inconclusos. No se debe reenviar ni modificar directamente el historial para simular un resultado.

## Alcance
Se comprueba con H2 y SMTP local de pruebas; no equivale a una garantía de entrega exactamente una vez en SMTP, no habilita correo externo ni afecta SII, clientes, ventas o stock. Mantener la modalidad de un escritor BFF y respaldar el volumen del historial antes de actualizar un entorno real.
