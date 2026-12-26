# BusinessFlow

BusinessFlow es una propuesta de plataforma SaaS para gestionar operaciones comerciales y financieras de PYMEs desde un único entorno, con enfoque en facturación electrónica, ventas, inventario, cobranzas, reportes e inteligencia artificial.

## Visión

Convertir la operación diaria de una empresa en un flujo conectado, desde el cliente hasta la cobranza, pasando por cotizaciones, ventas, facturación, inventario y análisis.

## Objetivo del MVP

- Registro de empresas y usuarios
- Gestión de clientes
- Catálogo de productos
- Cotizaciones y ventas
- Facturación electrónica
- Dashboard básico
- Reportes simples

## Arquitectura propuesta

- Frontend: React
- API Gateway
- Servicios: Auth, Company, Customer, Catalog, Inventory, Sales, Billing, Tax, Collection, Notification
- Persistencia: MySQL
- Cache: Redis
- Mensajería: RabbitMQ
- Almacenamiento de documentos: S3-compatible
- Observabilidad: Prometheus + Grafana + Spring Boot Admin

## Estructura inicial del repositorio

```text
businessflow/
├── landing/                  # Landing page comercial
├── docs/                     # Documentación de arquitectura y roadmap
├── infrastructure/           # Docker Compose y base de infraestructura
└── README.md
```

## Cómo empezar

1. Abre la landing page en el navegador.
2. Revisa la arquitectura y el roadmap.
3. Usa la infraestructura base como punto de partida para el desarrollo.
4. Completa `.env` con credenciales locales y arranca los microservicios con Docker:
   ```powershell
   Copy-Item .env.example .env
   # Completa .env localmente; no compartas ni confirmes esos valores.
   npm run dev
   ```
   o bien:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\start-dev.ps1
   ```
   El comando `npm run dev` inicia Compose y el frontend en `http://localhost:3000`; `start-dev.ps1` hace lo mismo en Windows. Gateway está disponible en `http://localhost:8080` y BFF en `http://localhost:8090`. Backend no publica su puerto en la configuración base; para diagnóstico local, el override lo liga a `127.0.0.1:8085`.

### Fuente de Productos e Inventario

En esta rama, React consume BFF → Gateway → backend para `/api/products`, `/api/inventory` y
`/api/sales-orders`. Los datos viven en el esquema MySQL `businessflow`: `product_entity`
es el catálogo y precio que usa Ventas; `inventory_item_entity` mantiene el saldo por SKU.
Confirmar una venta descuenta stock y una anulación elegible lo repone en el mismo registro mediante las reglas
del backend. Esta decisión no transfiere datos ni crea otra fuente de verdad.

`catalog-service` es un esqueleto con salud y métricas, sin API de negocio ni persistencia.
No se arranca con `npm run dev` ni con `docker compose up` sin perfiles. Su código sigue
compilándose en CI. Solo para el laboratorio:

```powershell
docker compose --profile catalog-lab up -d --build catalog-service
# Para verlo por loopback, añade también el override de diagnóstico.
docker compose -f docker-compose.yml -f docker-compose.debug.yml --profile catalog-lab up -d --build catalog-service
```

Si anteriormente estaba en ejecución, el cambio de perfil no lo detiene por sí solo.
En tu entorno local puedes detener solo ese contenedor con
`docker compose --profile catalog-lab stop catalog-service`; no borra datos ni volúmenes.
Si ya usas un override local, incluye el mismo conjunto de archivos para conservar el entorno.
Prometheus base no sondea el servicio opcional; no se considera una caída del stack.

### RabbitMQ: instalaciones nuevas y existentes

- **Instalación nueva:** no necesita `docker-compose.local.yml`. El Compose compartido usa el nombre de servicio `rabbitmq` y un volumen administrado por Compose (`rabbitmq_data`). Los dos scripts de arranque añaden el override local automáticamente solo si el archivo existe.
- **Instalación existente en esta notebook:** `docker-compose.local.yml` conserva fuera de Git la identidad local de RabbitMQ y la referencia exacta a su volumen actual. No lo borres ni lo reemplaces por el de otra máquina. Si haces un clon nuevo, recupera tu copia local antes de iniciar servicios. No arranques el stack existente sin verificar primero que el override apunta al volumen esperado.
- Puedes revisar la configuración efectiva sin iniciar ni detener contenedores:
  ```powershell
  docker compose -f .\docker-compose.yml -f .\docker-compose.local.yml config
  ```
  Esta preparación no detiene RabbitMQ ni ejecuta operaciones sobre volúmenes.

## Persistencia y seguridad de red

- Backend, Customer, Billing, Auth y Receipt usan esquemas MySQL separados según su propiedad (`businessflow`, `customer_db`, `billing_db`, `auth_db`, `receipt_db`) y Flyway con Hibernate `validate`. Auth y Receipt reciben su primera tabla mediante migraciones aditivas; los datos que solo existían en H2/memoria no son transferibles después de detener esos procesos.
- Gateway es el punto de entrada público de desarrollo en `http://localhost:8080`. Los servicios de negocio no publican puertos en el host; BFF, MySQL, RabbitMQ, Redis y herramientas locales quedan ligados a loopback cuando se publican.
- Para pruebas que necesiten acceder directamente a los puertos de microservicios, usa el override de diagnóstico, que solo los liga a `127.0.0.1`. Si existe el archivo RabbitMQ local, inclúyelo también:
  ```powershell
  $composeFiles = @("-f", ".\docker-compose.yml")
  if (Test-Path .\docker-compose.local.yml) {
    $composeFiles += @("-f", ".\docker-compose.local.yml")
  }
  $composeFiles += @("-f", ".\docker-compose.debug.yml", "up", "-d", "--build")
  docker compose @composeFiles
  ```
- En producción, añade TLS y un proxy perimetral, restringe puertos de administración y métricas, aplica autorización o mTLS servicio a servicio, gestiona/rota secretos fuera de Compose y conserva reglas de red de mínimo privilegio. El acceso por Gateway no sustituye estos controles internos.
- Las boletas son comprobantes internos; no se declara integración tributaria con el SII.

## Ejecutar con MySQL

1. Copiar `.env.example` a `.env` y sustituir los valores de ejemplo por las credenciales existentes de MySQL y RabbitMQ, una clave JWT local de al menos 32 bytes, las contraseñas de Admin/Grafana y cuentas de desarrollo autorizadas. No reutilices valores de ejemplo al conectar servicios con datos existentes.
2. Validar la configuración:
   ```bash
   docker compose config --quiet
   ```
3. Iniciar Compose y el frontend:
   ```bash
   npm run dev
   ```
MySQL estará disponible en `localhost:3311` después de que Compose inicie correctamente.
El backend usa MySQL por defecto y H2 se conserva únicamente para sus pruebas. Hibernate valida el esquema y no debe crear ni modificar tablas automáticamente.

## Entrega de documentos internos

Las boletas de este MVP son comprobantes internos de BusinessFlow. No son documentos tributarios electrónicos y el repositorio no acredita una integración con el SII.

### Comprobante automático al registrar el pago

- Crear una factura conserva el evento `invoice.created`, pero ya no genera una boleta automática.
- Marcar la factura como `Pagada` por el flujo administrativo guarda el estado y una solicitud de comprobante en la misma transacción de Billing. Un publicador reintenta hasta recibir confirmación de entrega de RabbitMQ a la cola durable `receipt.invoice.paid.queue`. Receipt guarda un único comprobante **automático** por factura, aun si el mensaje llega más de una vez.
- La nueva V3 de Billing es aditiva. En RabbitMQ con una cuenta de acceso restringido, habilitar la nueva cola y su binding `billing-events` / `invoice.paid` antes de probar; no borrar el volumen ni la cola histórica. No correr conjuntamente con una versión anterior de Receipt que consuma `invoice.created`. En bases existentes, acordar con el equipo el retiro del binding anterior para que no acumule nuevos mensajes; conservar los mensajes históricos hasta revisarlos.
- Los registros históricos no se modifican ni se usan como evidencia de pago. No se reprocesan facturas ya marcadas pagadas. La reversa administrativa en Billing no anula comprobantes ya emitidos; un flujo de anulación queda pendiente.
- El registro del pago no dispara un correo ni emite un documento tributario.

### Descargar factura o boleta como PDF

En **Facturas** y **Boletas**, usa **Descargar PDF** en la fila del registro. Las rutas del BFF son
`GET /api/invoices/{id}/pdf` y `GET /api/receipts/{id}/pdf`. El BFF consulta el detalle a través del Gateway
con el token de la sesión, aplica los mismos permisos de lectura y devuelve un adjunto sin caché.
El documento usa los datos guardados y se identifica como **interno, no válido como DTE del SII**.
La descarga no envía correos, no cambia el estado de pago y no emite nuevos registros.

### Enviar el PDF por correo con confirmación

- El botón **Enviar por correo** aparece solo para administradores cuando el BFF tiene habilitado el correo manual. Muestra la dirección registrada en Clientes y el nombre del PDF; solo **Confirmar envío** lo envía. No se acepta una dirección escrita en el formulario.
- La confirmación dura dos minutos, pertenece a la sesión que la abrió y se utiliza una sola vez. El servidor vuelve a leer el registro y el email antes de enviar. Si cambiaron, hay que solicitar una nueva vista previa.
- Para enviar una boleta se verifica que coincida con el cliente, monto y moneda CLP de su factura pagada. Una boleta histórica sin un vínculo consistente no se envía por este flujo.
- El servicio arranca con `DOCUMENT_MAIL_ENABLED=false`. Antes de habilitarlo en un ambiente de pruebas, configurar host SMTP, puerto y un remitente autorizado con las variables `DOCUMENT_MAIL_*` de `.env.example`, usando secretos fuera del repositorio. Se exige STARTTLS y validación del servidor; solo el SMTP local de pruebas sin credenciales puede desactivar STARTTLS. No habilitar el correo automático legado de Receipt al usar este flujo; `RECEIPT_MAIL_LEGACY_AUTO_ENABLED` también queda apagado por defecto.
- Esta versión usa una sola instancia del BFF, con confirmaciones en memoria. Un reinicio invalida las confirmaciones pendientes. El servidor registra aceptación o error de SMTP, no entrega al destinatario. No hay reintentos automáticos ni registro durable de entrega; si el resultado es incierto, revisar el proveedor antes de volver a enviar.

### Pruebas sin envío externo

Desde la raíz: `mvn -f services/bff-service/pom.xml test`. Con registros ficticios se prueban las descargas,
los permisos, el cambio de destinatario y la confirmación de un solo uso. Las pruebas de correo usan
un buzón SMTP que solo escucha en `127.0.0.1`; no usan credenciales ni se conectan a un proveedor externo.
En `frontend/`, ejecutar `node --test` y `npm run build`.

### Arranque desde una base nueva: módulo Clientes

Al iniciar, Flyway crea `customers` en `customer_db` con la migración V1.
Hibernate queda en `validate`: el arranque falla si el esquema no es compatible.
En una base previa sin historial de Flyway, se registra la versión base 0; la V1
usa `CREATE TABLE IF NOT EXISTS` y no borra ni transforma clientes existentes.
Antes de actualizar un ambiente compartido, respalda la base y verifica el esquema.

El workflow **BusinessFlow payment and documents** comprueba la migración en
MySQL nuevo sin forzar `ddl-auto=update`. También prueba la adopción de una tabla
existente (H2 en modo MySQL), compila el frontend y verifica factura, boleta
interna, descargas y adjuntos en un buzón local sin entrega externa.

### Antes de activar el correo manual en un ambiente real

- Mantén `DOCUMENT_MAIL_ENABLED=false` hasta definir el proveedor, el remitente,
  el monitoreo y quién puede aprobar envíos. En operación, usa STARTTLS y
  secretos del ambiente, nunca credenciales versionadas.
- Solo administradores pueden solicitar la vista previa y confirmar el envío.
  La descarga de PDF permanece disponible para usuarios autorizados aunque el
  correo se desactive.
- Una confirmación no se reutiliza. Si el proveedor no confirma el resultado,
  revisa primero el registro SMTP o el buzón de destino antes de abrir una
  confirmación nueva. “SMTP aceptó” no acredita la entrega al destinatario.

El botón **Ver historial de correo** muestra a administradores los últimos
15 intentos de cada factura o boleta, incluso con el correo deshabilitado. Un
intento se registra antes del contacto con SMTP. Si el proceso se detiene sin
guardar el resultado, el historial lo muestra sin resultado registrado; no
reintentes automáticamente. No se guardan destinatarios, tokens ni adjuntos.

En Compose el historial se guarda en el volumen `document_mail_history`.
Conserva y respalda ese volumen si necesitas el historial. El almacenamiento
actual es local al BFF y está pensado para una sola instancia; antes de escalar
el servicio, usa un almacén central y define una política de retención.

### Prueba aislada con Resend

Usa `docker-compose.resend-staging.yml` solo en un Docker desechable, sin
contenedores del proyecto ni datos reales. El Compose normal sigue con el
correo apagado. El archivo adicional exige `RESEND_STAGING_FROM`, una clave
de solo envío `RESEND_STAGING_API_KEY` y un único `RESEND_STAGING_RECIPIENT`.
Inyecta la clave desde secretos del entorno; nunca la pegues en el chat,
repositorio, artefactos ni registros.

Arranca con `docker compose -f docker-compose.yml -f docker-compose.resend-staging.yml up -d --build`,
tras compilar los JAR requeridos por el Compose base. La variante usa
`smtp.resend.com:587` con STARTTLS obligatorio. Crea únicamente un cliente y
una factura ficticios, revisa el destinatario y confirma el envío manual una
sola vez. Una dirección simulada de Resend sirve para probar estados, no
para demostrar recepción real: para eso, abre el adjunto en el buzón controlado
y compara el estado del proveedor con el historial de BusinessFlow.

- [SMTP](https://resend.com/docs/send-with-smtp)
- [Direcciones simuladas](https://resend.com/changelog/sending-test-emails)
