# Laboratorio Kafka de BusinessFlow

El override agrega un broker KRaft privado de Apache Kafka 4.1.2 para desarrollo y CI y habilita la auditoría de nuevas ventas confirmadas. El Compose base no cambia. Es un solo broker sin puertos al host, TLS/SASL ni replicación redundante. No usar datos reales ni desplegar este perfil. RabbitMQ conserva los flujos de boletas y pagos.

Desde la raíz y en un proyecto local desechable con las variables de desarrollo habituales:

```sh
docker compose -f docker-compose.yml -f docker-compose.kafka.yml up -d --build bff-service

docker compose -f docker-compose.yml -f docker-compose.kafka.yml exec -T kafka \
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --describe

docker compose -f docker-compose.yml -f docker-compose.kafka.yml exec -T kafka \
  /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 \
  --topic businessflow.ventas.v1 --from-beginning --timeout-ms 10000 \
  --property print.key=true
```

| Tópico | Particiones | Uso |
| --- | ---: | --- |
| businessflow.ventas.v1 | 3 | Auditoría `VentaConfirmada`, clave ID de venta |
| businessflow.facturas.v1 | 3 | Reservado |
| businessflow.boletas.v1 | 3 | Reservado |
| businessflow.anulaciones.v1 | 1 | Reservado |

La autocreación está desactivada y cada tópico tiene un factor de replicación de 1. El evento V1 no incluye nombre, correo ni detalles personales. Leer Kafka no dispara efectos en las ventas, existencias ni boletas. CI verifica ausencia de duplicados en el escenario ensayado, no entrega exactamente una vez: si se interrumpe el proceso entre la confirmación de Kafka y el marcado en MySQL, un consumidor futuro debe deduplicar por `eventId`.

## Prueba cruzada de recuperación

El flujo de CI de Kafka prueba ambas caídas dentro del **mismo** Compose desechable:
1. Kafka detenido: se confirma la venta, el stock se descuenta una sola vez y la
   auditoría queda en MySQL. RabbitMQ sigue generando la boleta interna al registrar
   el pago. Al volver Kafka, llega el evento con el mismo `eventId`.
2. RabbitMQ detenido: Kafka sigue publicando ventas. Facturación registra el pago y
   el importe figura en «Cobrado este mes», pero la boleta espera en la bandeja de
   salida de MySQL. Al volver RabbitMQ, se crea un único comprobante.
3. Los reintentos concurrentes por la API no duplican stock ni comprobantes. Los
   tópicos reservados siguen vacíos; no hay transferencia automática entre brokers.

Esto prueba una interrupción **con los servicios ya levantados**, no un arranque en frío
ni alta disponibilidad. Si un pago aparece como registrado sin boleta durante una caída,
no lo registres de nuevo ni emitas una segunda boleta manual; comprueba el estado del
broker y deja que el proceso retome el envío pendiente. No se usa correo externo ni SII.

[Imagen oficial](https://kafka.apache.org/41/getting-started/quickstart/) · [Ejemplo Kafka KRaft 4.1.2](https://github.com/apache/kafka/blob/4.1.2/docker/examples/docker-compose-files/single-node/plaintext/docker-compose.yml).
