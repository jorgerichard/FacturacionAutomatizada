# Control de envío manual de documentos internos

El envío requiere autorización ADMIN, vista previa de 2 minutos y confirmación explícita; no se modifican las reglas de destinatario ni la activación de SMTP.

## Confirmaciones simultáneas y recuperación
- La vista previa registra la revisión del historial (cantidad de intentos más reconciliaciones). Una intervención posterior invalida esa revisión.
- H2 incorpora una tabla `document_mail_pending` con unicidad por tipo de documento e ID. El bloqueo y el intento STARTED se confirman en una misma transacción **antes** de invocar SMTP. Dos confirmaciones separadas sobre la misma revisión no pueden generar dos envíos.
- Solo SMTP_ACCEPTED cierra el intento y libera el bloqueo en la misma transacción. Ante fallo SMTP (incluida pérdida de la respuesta tras DATA), se registra SMTP_UNCONFIRMED **sin liberar** el bloqueo. HTTP 502 no significa que el proveedor no haya aceptado el correo.
- Si el servicio se interrumpe, STARTED y su bloqueo permanecen. También se detectan intentos STARTED y SMTP_UNCONFIRMED históricos sin bloqueo. Cualquier intento ambiguo sin reconciliar devuelve HTTP 409 en nuevas vistas previas y confirmaciones. Otros documentos no se bloquean. 
- No se borra historial ni se libera automáticamente un intento ambiguo por tiempo. La reconciliación registra una decisión del operador y referencia a evidencia externa en una tabla separada, sin reescribir STARTED ni SMTP_UNCONFIRMED, ni inferir entrega. Un eventual reenvío manual requiere una vista previa nueva después de la reconciliación.

## Correlación de intentos con el servidor de correo
- Antes de SMTP se guarda el UUID del intento y su Message-ID previsto. El correo contiene ese Message-ID y la cabecera opaca X-BusinessFlow-Attempt-ID. No se guardan destinatarios, cuerpo, credenciales ni archivos.
- El historial ADMIN y el listado offline muestran ambos identificadores; los intentos históricos conservan Message-ID nulo cuando no existía. La referencia puede ayudar a buscar la aceptación en el proveedor, pero este podría reescribir o quitar cabeceras. Una coincidencia local no demuestra entrega real. Contrastar con evidencia independiente y mantener el bloqueo si no es concluyente.

## Reconciliación offline (solo operación de mantenimiento)
1. Mantener correo externo deshabilitado. Detener **todos** los BFF/escritores, confirmar que ningún SMTP esté en curso y respaldar el volumen H2 completo. No usar la utilidad con escritores activos: una llamada SMTP puede estar en curso sin conexión H2 abierta.
2. Usar exclusivamente una copia de laboratorio antes de operar con datos reales. La utilidad abre únicamente una base local existente (IFEXISTS) y no inicia Spring, SMTP ni un servidor HTTP. Se requiere acceso de operador al host/volumen; no se habilita por rol HTTP.
3. Listar los intentos pendientes sin datos de destinatarios. Contrastar individualmente UUID, Message-ID (si existe), documento, estado y horas de inicio/fin con registros concluyentes del servidor/proveedor. Si el resultado es ambiguo, no resolver. Si un documento tiene múltiples intentos históricos y uno con bloqueo persistente, verificar y reconciliar primero el dueño de ese bloqueo; los demás seguirán impidiendo enviar. La ausencia de un mensaje en una búsqueda no demuestra rechazo.
4. Registrar **PROVIDER_ACCEPTED** si existe evidencia de aceptación, **PROVIDER_NOT_ACCEPTED** solo si el proveedor confirma que no aceptó el mensaje. Indicar identificador del operador y referencia externa de evidencia (no incluir contenido personal ni secretos).
5. Comprobar que el intento ya no aparece pendiente y conservar tanto el respaldo como la evidencia. Solo después reiniciar un BFF actualizado. Una eventual repetición del envío exige nueva vista previa y confirmación; no hay reintento automático, ni se declara entrega.

Ejemplo de uso del JAR empaquetado, desde un entorno de mantenimiento con el volumen montado (el ejemplo no ejecuta SMTP):

```sh
java -Dloader.main=com.businessflow.bff.document.DocumentMailMaintenance -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher --writers-stopped list /var/lib/businessflow/document-mail-history
java -Dloader.main=com.businessflow.bff.document.DocumentMailMaintenance -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher --writers-stopped resolve /var/lib/businessflow/document-mail-history UUID PROVIDER_NOT_ACCEPTED operador REF_PROVEEDOR
```

Reemplazar UUID/operador/REF_PROVEEDOR por valores verificados. El segundo comando es una escritura de mantenimiento y requiere decisión expresa; no usarlo por vencimiento ni solo para desbloquear. El BFF actualizado mantiene una conexión H2 abierta durante cada llamada SMTP, lo que impide abrir el archivo desde un proceso de mantenimiento separado durante el envío. Aun así, la exclusividad H2 no reemplaza detener todos los procesos BFF (especialmente versiones anteriores). La tabla nueva es aditiva, la decisión no es modificable por la utilidad, y se confirma junto a la liberación del bloqueo en una transacción. El historial de la interfaz muestra la reconciliación pero no expone operador/referencia. Validar físicamente la copia y su restauración antes de una intervención real. No revertir a binarios anteriores sobre una base reconciliada sin analizar compatibilidad (los STARTED y SMTP_UNCONFIRMED originales permanecerán; versiones antiguas pueden no bloquear estos últimos).

## Alcance
Se comprueba con H2 y SMTP local de pruebas; no equivale a una garantía de entrega exactamente una vez en SMTP, no habilita correo externo ni afecta SII, clientes, ventas o stock. Mantener la modalidad de un escritor BFF y respaldar el volumen del historial antes de actualizar un entorno real.
