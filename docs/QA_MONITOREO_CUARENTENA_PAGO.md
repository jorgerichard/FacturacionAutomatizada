# Monitoreo de cuarentena de pagos (RabbitMQ y Prometheus)

## Alcance
Receipt Service ya publica métricas mediante Actuator. Prometheus incorpora el objetivo interno `receipt-service:8087`; se registran contadores de publicaciones en la cuarentena, con etiquetas de motivo y resultado acotadas. No se modifican las colas, el contenido de los pagos ni las reglas de emisión; no se instala un consumidor de cuarentena.

## Consultas y alertas
Desde el servidor local, abrir Prometheus en http://127.0.0.1:9091/alerts. Las reglas se cargan desde `monitoring/receipt-alerts.yml`.

- `ReceiptPaymentQuarantined`: una o más publicaciones confirmadas durante la ventana de 15 minutos. El motivo indica la clase de anomalía, no identifica al cliente.
- `ReceiptQuarantinePublicationFailed`: publicación no confirmada o devuelta; la entrega original se conserva para reintento.
- `ReceiptMetricsUnavailable`: objetivo de Receipt ausente o DOWN por dos minutos.
- Consultar `businessflow_receipt_payment_quarantine_total`, filtrando por `outcome="confirmed"` o `outcome="failed"` y `reason`. Los motivos permitidos son INVALID_EVENT, NO_VERIFIABLE_PAYMENT, PAYMENT_MISMATCH, RECEIPT_CONFLICT y OTHER. Cero intentos no significa necesariamente cero mensajes históricos.
- Los contadores son del proceso, se reinician con el servicio y pueden contar duplicados de evidencia por redelivery. Las reglas detectan incrementos observados entre scrapes; si el proceso se reinicia antes del siguiente scrape, un incremento podría no observarse. Las alertas son visibles en Prometheus; no hay Alertmanager ni notificación externa añadidos.

## Procedimiento de revisión sin alterar mensajes
1. Verificar los contadores reales de las dos colas en el broker autorizado, sin leer el contenido:
   `docker compose exec rabbitmq rabbitmqctl list_queues name messages_ready messages_unacknowledged`
2. Un backlog en `receipt.invoice.paid.quarantine` es evidencia que permanece aun cuando se reinicien los contadores. Registrar cantidad, fecha, operador y motivo; no exportar datos personales a sistemas de métricas.
3. Si hay errores de publicación, verificar conexión y binding de cuarentena y la disponibilidad de Billing; no purgar/recrear colas ni confirmar manualmente entregas.
4. Cualquier conciliación individual exige comparar el pago histórico autenticado de Billing con el documento existente y preservar la evidencia. No reinyectar, anular ni crear boletas automáticamente.
5. Antes de producción definir retención, acceso mínimo, persistencia de métricas y canal seguro de alertas. La restauración y conciliación de datos reales sigue requiriendo respaldo.

## Pruebas previstas
La prueba unitaria verifica que solo una confirmación positiva no devuelta incrementa el contador confirmado; NACK y devoluciones incrementan el de fallo; la etiqueta inesperada cae en OTHER. El flujo CI usa una instancia aislada de Prometheus, una lectura inicial de cero, dos eventos de pago ficticios y comprueba tanto la métrica por motivo como las alertas. Además mantiene las aserciones sobre boleta auténtica única y ausencia de boletas falsas. No se envía ningún DTE al SII.

Las reglas se evalúan cada 15 segundos. CI ejecuta `promtool check config` y `promtool test rules` con casos deterministas; la validación de ejecución exige que ambos motivos aparezcan en la expresión PromQL y en el estado firing de la API de reglas, no solamente que exista una métrica. Si no aparecen, se conserva el estado de las reglas como diagnóstico.
