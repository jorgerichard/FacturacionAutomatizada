# BusinessFlow: casos de prueba y control de entrega

Alcance: facturas, pagos, boletas internas, PDF y envío manual. Rama de trabajo: `feature/payment-receipt-flow`. [PR #3](https://github.com/jorgerichard/FacturacionAutomatizada/pull/3) se mantiene en borrador. Los PDF son documentos internos, no DTE del SII. Usar solo datos ficticios y correo local al ejecutar esta matriz.

## Casos y evidencia

| ID | Prioridad | Acción | Resultado esperado | Estado y evidencia |
| --- | --- | --- | --- | --- |
| QA-01 | P0 | Arrancar con MySQL vacío. | Flyway crea el esquema de clientes y el servicio inicia con validación del esquema. | Aprobado: [prueba integral](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). |
| QA-02 | P0 | Arrancar con una tabla antigua de clientes, un registro ficticio y sin historial de Flyway. | Flyway aplica V1; el servicio arranca; el cliente conserva ID, nombre, RUT y correo, sin duplicarse. | Aprobado sobre MySQL en [GitHub Actions](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). No valida otros esquemas ni datos reales. |
| QA-03 | P0 | Crear una factura pendiente, marcarla pagada y repetir la confirmación. | No hay boleta antes del pago. Después del pago existe una sola boleta automática. | Aprobado por API y desde la pantalla en la [prueba integral](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). |
| QA-04 | P0 | Enviar un estado de pago vacío o no admitido a una factura pendiente. | HTTP 400. La factura permanece pendiente y no se registra ninguna solicitud de boleta. | Aprobado por `PaymentReceiptHttpTest` en [Billing](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671884952/job/156357574493). |
| QA-05 | P0 | Descargar factura y boleta con una sesión válida y enviar los PDF a un buzón SMTP local de prueba. | Se reciben dos adjuntos correspondientes a los documentos descargados; la previsualización no envía correo. | Aprobado en la [prueba integral](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). |
| QA-06 | P0 | Verificar permisos, configuración por defecto y fallo del SMTP local. | El usuario normal no puede enviar; el correo arranca desactivado. Un fallo queda no confirmado y repetir la misma confirmación no duplica el intento. | Aprobado en la [prueba integral](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). No prueba entrega externa. |
| QA-07 | P1 | Lanzar ráfagas de 100 y 500 solicitudes de listado y descarga. | Registrar errores y p95 por operación. | Ejecutado sin errores en [CI](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50668678876). Es una prueba de laboratorio, no 500 usuarios sostenidos. |
| QA-08 | P0 | Detener RabbitMQ en un Compose aislado, confirmar un pago ficticio y recuperar el broker. | El pago y la solicitud quedan persistidos; tras recuperar RabbitMQ se crea exactamente una boleta sin intervención manual. | Pendiente de prueba integral. El publicador ya tiene pruebas unitarias de confirmación y rechazo. |
| QA-09 | P0 despliegue | Restaurar una copia autorizada y probar las migraciones en un entorno separado. | La versión inicia, se conservan los datos y se puede restaurar la copia si falla. | Pendiente antes de desplegar sobre datos existentes. |
| QA-10 | P0 correo externo | Con una clave nueva y autorización aparte, probar una factura ficticia a un buzón de prueba. | El proveedor acepta el envío y el PDF llega al buzón; aceptación SMTP y entrega se registran como evidencias distintas. | En pausa. Resend no es requisito para ejecutar los casos locales. |

## Gestión de la entrega

- **Cada cambio:** registrar caso, commit, resultado y enlace a la evidencia en el PR. Si falla un caso, anotar versión, datos ficticios, pasos, esperado y observado; no incluir claves ni datos personales.
- **Antes de fusionar:** revisar la CI general y la integral del último commit. Resolver fallos P0 del flujo local. Mantener el borrador hasta una decisión explícita.
- **Antes de desplegar:** probar restauración y migración sobre una copia autorizada (QA-09). Revisar colas y evitar ejecutar consumidores antiguos y nuevos en paralelo. Mantener el correo desactivado hasta aprobación y evidencia de entrega (QA-10).
- **Siguiente prueba prioritaria:** QA-08; una prueba de carga exitosa no verifica recuperación ante una interrupción de mensajería.
