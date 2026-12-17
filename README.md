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

## Enviar boletas por correo

Al crear una boleta, `receipt-service` consulta el email del cliente y envía un comprobante HTML por SMTP. Para activarlo, define estas variables antes de levantar Docker Compose:

```powershell
$env:SMTP_HOST = "smtp.gmail.com"
$env:SMTP_PORT = "587"
$env:SMTP_USERNAME = "tu-cuenta@gmail.com"
$env:SMTP_PASSWORD = "tu-clave-de-aplicacion"
$env:SMTP_FROM = "tu-cuenta@gmail.com"
docker compose up -d --build receipt-service
```

`SMTP_PASSWORD` debe ser una clave de aplicación del proveedor, no la contraseña personal. Si `SMTP_HOST` queda vacío, la boleta se crea normalmente pero no se intenta enviar correo.

Las boletas de este MVP son comprobantes internos de BusinessFlow. No son documentos tributarios electrónicos y el repositorio no acredita una integración con el SII.

### Comprobante automático al registrar el pago

- Crear una factura conserva el evento `invoice.created`, pero ya no genera una boleta automática.
- Marcar la factura como `Pagada` por el flujo administrativo guarda el estado y una solicitud de comprobante en la misma transacción de Billing. Un publicador reintenta hasta recibir confirmación de entrega de RabbitMQ a la cola durable `receipt.invoice.paid.queue`. Receipt guarda un único comprobante **automático** por factura, aun si el mensaje llega más de una vez.
- La nueva V3 de Billing es aditiva. En RabbitMQ con una cuenta de acceso restringido, habilitar la nueva cola y su binding `billing-events` / `invoice.paid` antes de probar; no borrar el volumen ni la cola histórica. No correr conjuntamente con una versión anterior de Receipt que consuma `invoice.created`. En bases existentes, acordar con el equipo el retiro del binding anterior para que no acumule nuevos mensajes; conservar los mensajes históricos hasta revisarlos.
- Los registros históricos no se modifican ni se usan como evidencia de pago. No se reprocesan facturas ya marcadas pagadas. La reversa administrativa en Billing no anula comprobantes ya emitidos; un flujo de anulación queda pendiente.
- Este flujo no activa correo automático ni PDF, y no emite documentos tributarios. El formulario manual y su correo HTML previo se mantienen aparte.

### Descargar factura o boleta como PDF

En **Facturas** y **Boletas**, usa **Descargar PDF** en la fila del registro. Las rutas del BFF son
`GET /api/invoices/{id}/pdf` y `GET /api/receipts/{id}/pdf`. El BFF consulta el detalle a través del Gateway
con el token de la sesión, aplica los mismos permisos de lectura y devuelve un adjunto sin caché.
El documento usa los datos guardados y se identifica como **interno, no válido como DTE del SII**.
La descarga no envía correos, no cambia el estado de pago y no emite nuevos registros.

### Prueba de correo con PDF adjunto (sin envío externo)

Desde la raíz: `mvn -f services/bff-service/pom.xml -Dtest=BusinessDocumentHttpTest test`.
La prueba descarga ambos tipos de PDF con datos ficticios y los envía a un buzón SMTP
levantado dentro de la prueba, en `127.0.0.1`, sin credenciales ni conexión a un proveedor de correo.
Comprueba el destinatario de prueba, el tipo de documento y que los bytes del adjunto
coincidan con el PDF descargado.

El BFF solo incorpora la composición del mensaje, **sin botón, API ni disparador para enviar**
a clientes. No modifica el correo HTML manual existente de Receipt. Para habilitar envíos reales
quedan por definir el destinatario validado, el disparador, el registro de entrega y los reintentos.
