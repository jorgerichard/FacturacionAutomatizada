# QA: recuperación fría de persistencia completa del laboratorio BusinessFlow

**Solo datos sintéticos; no se conecta a instalaciones ni envía correo real.** El workflow obtiene el candidato a708ec7 (Backend V15, Billing V7, Receipt V2); usa dos proyectos Docker distintos, redes internas, ningún puerto publicado, volúmenes propios y un servidor Mailpit aislado con destinatario permitido `restore-fixture@example.test`. No se comparte ni publica un respaldo.

## Escenario verificable
1. Confirmar dos ventas y comprobar dos eventos Kafka (clave, ID, contenido y partición/offset); los otros tres tópicos reservados quedan vacíos. Generar primera factura pagada y boleta; enviar manualmente los dos documentos **solo a Mailpit**, comprobar los dos registros SMTP_ACCEPTED y preparar una vista previa sin enviar.
2. Detener Receipt, registrar pago de segunda factura y esperar confirmación del productor en MySQL. Debe quedar exactamente un mensaje listo, durable y no consumido en `receipt.invoice.paid.queue`.
3. Detener escritores y volcar las cinco bases MySQL. Detener Kafka, RabbitMQ y Mailpit; comprobar que los volúmenes no estén montados por contenedores en ejecución. Archivar en frío H2 (`document_mail_history`), RabbitMQ (`rabbitmq_data`) y Kafka (`kafka_lab_data`), preservando permisos/propietarios; SHA-256 de los cuatro respaldos.
4. Restaurar en proyecto distinto y volúmenes vacíos verificados por etiquetas. Antes de permitir consumidores, iniciar solo brokers; comprobar la cola que contiene un pago, los cuatro tópicos, 3/3/3/1 particiones, offsets y dos registros Kafka idénticos.
5. Iniciar el sistema, comprobar dos boletas con ID único, saldo de inventario 5, recuperación del pago pendiente sin duplicar efectos y sin nuevo correo; comprobar por API el historial H2 idéntico y que la vista previa antigua no autoriza un envío.

Marcadores obligatorios: QA_FULL_RESTORE MAIL_HISTORY_SOURCE, COLD_BACKUP, BROKERS_RESTORED, H2_HISTORY y END_TO_END PASS.

## Alcance y precauciones operativas
- El ensayo conserva las cinco bases MySQL, el historial H2 y volúmenes de los dos brokers **de un solo nodo del laboratorio**, no alta disponibilidad, clúster multinodo, replicación ni grupos/offsets de consumidores de producción. No se respaldan sesiones Redis, imágenes Docker ni correo del proveedor; Kafka audit-only no tiene consumidor productivo.
- Para un RabbitMQ real, conservar versión, identidad de nodo, hostname, cookie y configuración y validar compatibilidad; el laboratorio usa `rabbit@rabbitmq` estable únicamente dentro de redes separadas. Kafka KRaft exige misma identidad de cluster/nodo, log dirs y metadatos si se restaura en frío. Estos respaldos no sustituyen estrategia oficial de recuperación productiva.
- Inventariar los volúmenes reales, versiones y topología; cortar escrituras; verificar estado de los outbox y colas; detener los procesos antes de archivar; cifrar y proteger los respaldos y sus checksums. Restaurar primero sin consumidores, sin conexión SMTP real y en un entorno independiente. No cambiar automáticamente la identidad de un broker existente.
- Replicar/restaurar una copia anterior a escrituras nuevas puede perder transacciones. Conciliar todos los eventos, pagos, entregas e intentos SMTP inciertos antes de reactivar tráfico. No reenviar correos automáticamente porque figure STARTED o SMTP_UNCONFIRMED.
- No se modifica main, producción, datos reales ni SII. La aprobación se basa en los marcadores y el resultado del workflow, no en la mera existencia del script.
