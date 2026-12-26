# Reporte de validación de BusinessFlow

**Última actualización:** 2026-11-16

**Alcance:** validación de Docker/MySQL local, respaldos, comparación de esquemas, una migración aditiva autorizada y pruebas HTTP limitadas. No se inició el stack completo ni se modificaron datos existentes.

> Las secciones fechadas abajo conservan resultados históricos. La sección final, “Reevaluación con Docker Desktop activo”, es la fuente de verdad para el estado actual del entorno y supersede cualquier estado anterior de contenedores o `.env`.

## Resumen ejecutivo

- Docker Engine 29.5.2 respondió. El contenedor MySQL existente `businessflow-mysql` está `running` y `healthy`, conservando el volumen `businessflow_mysql_data`.
- Se respaldaron las bases `businessflow`, `customer_db` y `billing_db` antes de probar los servicios. Los tres archivos y sus hashes SHA-256 se verificaron; los respaldos están fuera del repositorio.
- Customer y Billing arrancaron temporalmente conectados a sus bases existentes, ambos con `ddl-auto=validate`. Sus endpoints de salud y listados devolvieron HTTP 200.
- Se aplicó la migración Flyway V1 autorizada, que creó únicamente `company_entity`; el backend arrancó con MySQL y `ddl-auto=validate`, y `GET /api/health` devolvió HTTP 200 en el puerto 8085.
- El backend ahora escucha por defecto en 8085, alineado con Compose. Su configuración anterior en 8080 colisionaba con Gateway.
- No existe `.env`. El Compose valida con valores temporales y define los 20 servicios, pero los secretos locales requeridos faltan. No se inició el resto del stack.
- No se verificaron autenticación, Gateway/BFF, productos, inventario, cotizaciones, facturación desde el backend, boletas, dashboard, RabbitMQ, Redis ni persistencia tras reiniciar.

## Estado de Docker y configuración local

- `docker info` respondió con Docker Engine 29.5.2.
- El contenedor preexistente `businessflow-mysql` se inició sin recrearlo y alcanzó `healthy`. Mantiene el volumen nombrado `businessflow_mysql_data`.
- `docker compose ps -a`: MySQL está `Up (healthy)`; los otros 19 servicios no están ejecutándose (los contenedores de inicialización ya finalizaron).
- `.env` no existe. No se copiaron ni generaron credenciales. `.env.example` deja vacías estas variables requeridas para el Compose:
  - `DB_PASSWORD`
  - `MYSQL_ROOT_PASSWORD`
  - `RABBITMQ_PASSWORD`
  - `JWT_SECRET`
  - `ADMIN_SERVER_PASSWORD`
  - `GRAFANA_ADMIN_PASSWORD`
  - `BUSINESSFLOW_SEED_ADMIN_USERNAME`
  - `BUSINESSFLOW_SEED_ADMIN_PASSWORD`
  - `BUSINESSFLOW_SEED_USER_USERNAME`
  - `BUSINESSFLOW_SEED_USER_PASSWORD`
- `docker compose config --quiet` y `docker compose config --services` validaron la definición actual con valores temporales, mostrando 20 servicios. Esa validación no confirma los secretos locales ni el estado de todos los contenedores.
- No se inició el stack completo porque no hay `.env` con valores locales configurados.

## Cambios realizados en esta continuación

- `backend/pom.xml`: dependencias Flyway para MySQL.
- `backend/src/main/resources/db/migration/V1__create_company_entity.sql`: migración aditiva para la entidad ausente.
- `backend/src/main/resources/application.properties`: baseline Flyway en versión 0.
- `backend/src/test/resources/application.properties`: Flyway desactivado en la base H2 de pruebas.
- `backend/src/main/java/com/businessflow/config/DataSeeder.java`: datos demo opt-in, desactivados por defecto.
- `backend/src/main/resources/application.yml`: puerto por defecto alineado a 8085.
- `docker-compose.yml` y `.env.example`: opción explícita para la siembra demo.

## Respaldos e inspección de esquemas

Se generaron antes de las pruebas, fuera del repositorio:

| Base | Archivo | Tamaño | Tablas | SHA-256 |
|---|---|---:|---:|---|
| `businessflow` | `C:\Users\PC\businessflow-backups\20261109-210043\businessflow.sql` | 7424 bytes | 6 | `b6811ebb4072d73f1f4d0c2cd8fe821b171f06a01a1cf980fd07c3a5b748b78a` |
| `customer_db` | `C:\Users\PC\businessflow-backups\20261109-210043\customer_db.sql` | 2329 bytes | 1 | `48af4ca6d6eeed4e59cbf6198bd95c59ac522e0feb69f3f6055ef9a898f8688f` |
| `billing_db` | `C:\Users\PC\businessflow-backups\20261109-210043\billing_db.sql` | 2499 bytes | 1 | `dc347af553f462d9b50c89f5d41cad786ad7e4e3ce486f9c0a993546a2ba2aa4` |

Cada respaldo tiene un archivo `.sha256`; los hashes y tamaños se comprobaron. Se inspeccionaron nombres, columnas, tipos, nulabilidad, claves e interrelaciones, sin consultar datos personales ni escribir en las bases.

| Base / servicio | Resultado de comparación |
|---|---|
| `businessflow` / backend principal | Las seis tablas preexistentes (`app_user`, `customer_entity`, `inventory_item_entity`, `invoice_entity`, `product_entity`, `quotation_entity`) corresponden a entidades JPA. `company_entity` faltaba y fue creada por la migración V1 autorizada. |
| `customer_db` / Customer | La tabla `customers` y sus columnas son compatibles con `CustomerEntity`. |
| `billing_db` / Billing | La tabla `billing_invoices` y sus columnas son compatibles con `InvoiceEntity`. |

La base no tenía historial Flyway. Flyway registró un baseline en versión 0 y aplicó `V1__create_company_entity.sql` correctamente (versión actual 1). La migración solo crea `company_entity` con `id`, `name`, `rut` y `address`; las seis tablas preexistentes no se modificaron. Se comprobó que la nueva tabla no contiene filas de demostración.

El backend usa el driver MySQL en ejecución; H2 sigue limitado a pruebas. Su `ddl-auto=validate` se mantuvo. La siembra de demostración quedó protegida por `BUSINESSFLOW_SEED_DEMO_DATA_ENABLED=false` por defecto y solo se habilita expresamente con `true`.

## Pruebas reales de servicios y HTTP

Customer y Billing se empaquetaron y arrancaron como procesos locales temporales contra `localhost:3311`, con credenciales recuperadas en memoria de la configuración del contenedor MySQL; no se imprimieron ni persistieron. Ambos usaron sus esquemas existentes y validación del esquema. El backend se probó de igual forma tras la migración. Los procesos temporales se detuvieron al terminar.

| Servicio | Endpoint | Resultado |
|---|---|---:|
| Customer | `GET /api/health` | HTTP 200 |
| Customer | `GET /api/customers` | HTTP 200 |
| Billing | `GET /api/health` | HTTP 200 |
| Billing | `GET /api/invoices` | HTTP 200 |
| Backend principal | Inicio con MySQL y `ddl-auto=validate` | Correcto; Flyway V1 y Hibernate validate |
| Backend principal | `GET /api/health` en puerto 8085 | HTTP 200 |

Los listados solo se comprobaron por código HTTP; no se registraron ni devolvieron datos de clientes o facturas en este informe. No se crearon ni actualizaron registros. Que los procesos temporales iniciaran correctamente no equivale a verificar persistencia tras reiniciar.

### Estado de endpoints solicitados

| Área | Estado |
|---|---|
| Autenticación / JWT | Pendiente; Auth Service sigue configurado con H2. No se usaron cuentas ni tokens. |
| Clientes | Customer directo respondió 200; el flujo frontend → BFF/Gateway no fue probado. |
| Productos e inventario | Pendiente; no se validaron HTTP autenticado ni el flujo frontend/Gateway. |
| Cotizaciones y dashboard | Pendiente; no se validaron HTTP autenticado ni el flujo frontend/Gateway. |
| Facturas | Billing directo respondió 200 en listado; flujo completo pendiente. |
| Boletas | Pendiente; no se comprobó el BFF/Gateway/Receipt por HTTP. Receipt conserva almacenamiento en memoria. |
| Persistencia tras reinicio | Pendiente; no se hicieron escrituras de prueba. |

El BFF tiene rutas GET/POST para boletas y Gateway incluye rutas al backend para productos, inventario, cotizaciones y dashboard; estas rutas no se han validado con solicitudes HTTP reales. No se declara resuelto el 403 de clientes, los 500 de recursos del backend ni el 404 de boletas reportados anteriormente.

## Compilación y otras validaciones

| Validación | Resultado |
|---|---|
| Compose con variables temporales | Correcto; 20 servicios definidos |
| `mvn --batch-mode -q -DskipTests package` en los 10 módulos | Correcto en la validación previa; Customer y Billing también se empaquetaron para la prueba HTTP actual |
| `mvn --batch-mode test` en Backend | Correcto; 17 pruebas, 0 fallos |
| Pruebas Maven reportadas previamente | 22 correctas entre Backend, Auth, Catalog, Receipt, Gateway, BFF, Eureka y Admin; Backend se volvió a ejecutar ahora con 17/17 correctas |
| Build frontend (`npm run build --prefix frontend`) | Correcto en la validación previa |
| Customer y Billing contra MySQL existente | Inicio, validación de esquema y endpoints comprobados con HTTP 200 |
| Backend contra MySQL existente | Flyway V1 aplicada; inicio y salud HTTP 200 con `ddl-auto=validate` |
| RabbitMQ, Redis, SMTP y observabilidad | No probados |
| Integración SII | No implementada/verificada; las boletas son comprobantes internos |

## Servicios y comandos

Los puertos configurados se mantienen: MySQL `3311:3306`, Gateway `8080`, backend `8085`, BFF `8090` y Eureka `8761`. Solo MySQL quedó iniciado en Docker; los servicios Java se ejecutaron temporalmente como procesos locales y se detuvieron. No se levantó el Compose completo.

Cuando se completen localmente las variables requeridas en `.env`, validar y arrancar sin borrar volúmenes:

```powershell
docker compose config --quiet
docker compose config --services
docker compose up -d
docker compose ps -a
```

Para detener conservando datos:

```powershell
docker compose stop
```

O quitar contenedores y red, conservando volúmenes:

```powershell
docker compose down
```

**No ejecutar `docker compose down -v`.** La migración de `company_entity` ya está aplicada. La siembra demo permanece desactivada por defecto; no la habilites sobre datos existentes sin autorización.

## Pendientes antes de declarar integración funcional

1. Completar en `.env` las variables vacías enumeradas arriba, sin compartir sus valores.
2. Completar la prueba de autenticación con cuentas autorizadas configuradas localmente y validar Gateway/BFF y rutas HTTP protegidas.
3. Investigar los errores HTTP reportados desde el frontend con los servicios activos; las rutas backend todavía requieren pruebas autenticadas.
4. Migrar Auth de H2 y persistir Receipt solo después de acordar el esquema/propiedad de datos.
5. Probar RabbitMQ, Redis, observabilidad, flujos de facturación y persistencia después de reiniciar; no enviar correos reales.

## Revisión de preparación para Pull Request (16-11-2026)

Esta sección actualiza el estado de la revisión pre-PR. No se hizo merge, commit ni push. La rama sigue siendo `feature/billing-customer-integration`; los cambios de esta revisión permanecen locales.

### Cambios y verificaciones adicionales

- Billing reemplaza `invoiceRepository.count() + 1` por una secuencia transaccional bloqueada en MySQL (`PESSIMISTIC_WRITE`) y añade un índice único sobre `billing_invoices.number`.
- Flyway de Billing maneja instalaciones nuevas con V1 y bases existentes con baseline V1 seguido de V2. La secuencia se inicializa a partir del mayor número `FAC-n` existente.
- `CustomerIntegrationClient` distingue cliente inexistente (404), timeout (504), indisponibilidad de red (503) y otras respuestas inválidas o errores downstream (502). Tiene límites de conexión/lectura; se añadieron pruebas unitarias para estos casos.
- El frontend envía `customerId` al crear/editar facturas. BFF enruta los recursos de negocio a Gateway; cambió el tratamiento de respuestas downstream para conservar sus códigos HTTP, incluidos los errores.
- Auth normaliza los roles firmados a `ADMIN`/`USER`. Gateway rechaza token ausente/inválido (401), restringe escrituras a ADMIN y permite lecturas a USER/ADMIN. Backend deriva sus autoridades de los roles firmados.
- Backend y Billing mantienen `ddl-auto=validate`. La migración aditiva V2 de Backend usa `CREATE TABLE IF NOT EXISTS` para las tablas que falten.
- README corrige los puertos de Backend (8085), Gateway (8080) y BFF (8090), y declara que Auth usa H2, Receipt usa memoria y las boletas no son documentos tributarios SII.

### MySQL, respaldos y migraciones

Antes de probar las migraciones se guardaron respaldos verificables fuera del repositorio en `C:\Users\PC\businessflow-backups\pre-pr-review-20261109`:

| Base | Tamaño | SHA-256 |
|---|---:|---|
| `businessflow` | 9673 bytes | `7AB8ABEF013055396FD99A5E6332F95771D23247E7E8E3ACA6AEDE97D4849E87` |
| `customer_db` | 2284 bytes | `8A7A0FAE7D24702A614F41A33DA202F0A360FA7807F58DF860A743EBA35C5797` |
| `billing_db` | 2459 bytes | `8665A92E48670DBBFB05A90D5B8962DE8541FC5CF25EA62249891954B7D04421` |

Con el contenedor MySQL existente y esas copias previas:

- Backend validó tres migraciones Flyway y aplicó V2; el historial quedó con versiones 0, 1 y 2 exitosas. Luego arrancó con Hibernate `validate` y `GET /api/health` devolvió HTTP 200.
- Billing creó el historial Flyway, baselined la base existente en versión 1 y aplicó V2. Se comprobó que la secuencia `invoice` inicia en un valor positivo y que `uk_billing_invoices_number` es único. Billing inició con `ddl-auto=validate` y `GET /api/health` devolvió HTTP 200.
- Billing registró advertencias de Eureka al probarlo fuera de la red Compose (`eureka-server` no resolvía); esto no impidió el arranque ni el health check, pero no verifica descubrimiento en el stack completo.
- No se crearon facturas, clientes ni datos demo durante la validación. Tampoco se verificó concurrencia creando escrituras reales.
- Customer respondió HTTP 200 en salud y listado durante la prueba MySQL previa del 09-11; esa prueba no equivale a una validación de su flujo por Gateway/BFF.

### Estado de ejecución y configuración local

- Docker Engine responde (versión 29.5.2) y `docker compose config --quiet` valida la configuración usando variables temporales solo para ese proceso. `docker compose config --services` lista exactamente 20 servicios.
- `.env` existe y está excluido por `.gitignore`, pero las siguientes variables obligatorias están vacías o faltan; sus valores no se imprimieron:
  `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`, `ADMIN_SERVER_PASSWORD`, `GRAFANA_ADMIN_PASSWORD`, `BUSINESSFLOW_SEED_ADMIN_USERNAME`, `BUSINESSFLOW_SEED_ADMIN_PASSWORD`, `BUSINESSFLOW_SEED_USER_USERNAME`, `BUSINESSFLOW_SEED_USER_PASSWORD`.
- Al revisar el estado actual (16-11-2026), los contenedores BusinessFlow aparecen detenidos, incluido MySQL. No se inició ni recreó ninguno, no se tocaron volúmenes y no se ejecutó `down -v`.
- Sin los valores locales y sin MySQL/RabbitMQ activos no fue posible probar login real, Gateway/BFF end-to-end, operaciones HTTP de negocio, eventos, Redis ni persistencia tras reiniciar. No se usaron cuentas ni credenciales de desarrollo.

### Calidad comprobada

| Módulo / validación | Resultado |
|---|---|
| Backend | Maven test: 19 pruebas, 0 fallos |
| Auth Service | Maven test: 2 pruebas, 0 fallos |
| Customer Service | Maven test: 1 prueba, 0 fallos |
| Billing Service | Maven test: 6 pruebas, 0 fallos |
| Gateway | Maven test: 7 pruebas, 0 fallos (actualizado el 16-11) |
| Catalog Service | Maven test: 1 prueba, 0 fallos |
| Receipt Service | Maven test: 5 pruebas, 0 fallos (actualizado el 16-11) |
| BFF, Eureka, Admin | Maven test lifecycle: BUILD SUCCESS; estos módulos no tienen pruebas Surefire |
| Frontend | `npm run build --prefix frontend`: correcto |
| Script local | `node --check scripts/dev.js`: correcto |
| Compose | Configuración válida y 20 servicios |
| Git | `git diff --check`: correcto |

Total registrado: 41 pruebas entre los módulos con pruebas; ninguna falló. Los tests del Gateway confirman la decisión 401/403 y que peticiones autorizadas pasan el filtro, pero no prueban una respuesta funcional del servicio upstream.

### Bloqueos para el Pull Request

**Críticos / requieren resolución o aceptación explícita antes del merge**

1. No hay evidencia de integración completa con cuentas locales autorizadas: login/perfil, frontend → BFF → Gateway → servicios, ni códigos HTTP reales de clientes, catálogo, inventario, cotizaciones, facturas, boletas y dashboard.
2. La configuración actual de Compose no publica Auth, Customer, Catalog, Billing, Receipt ni Backend en el host; Gateway sigue publicado para desarrollo. Las reglas se comprobaron en pruebas del filtro JWT, no en un stack HTTP completo. Antes de producción deben revisarse también la segmentación de red, TLS, secretos y controles de identidad entre servicios.

**Importantes**

1. Auth ya usa MySQL/Flyway en los cambios actuales, pero `auth_db` no tiene usuarios migrados. La copia de las dos cuentas existentes de `businessflow.app_user` requiere autorización explícita y no se hizo; login real sigue pendiente.
2. Receipt ya tiene persistencia JPA/MySQL y Flyway V1; falta una prueba HTTP de persistencia después de reiniciar con la aplicación actual.
3. Falta prueba de creación concurrente de facturas y persistencia posterior al reinicio con MySQL/RabbitMQ. Las pruebas unitarias no sustituyen esa prueba de integración.
4. El `.env` local está incompleto. Completar en la máquina del usuario las variables listadas en la última sección, sin compartir sus valores; después comprobar las credenciales existentes antes de arrancar servicios.
5. Se necesita validar desde el navegador la corrección del contrato JSON/IDs y los errores HTTP reportados anteriormente; el build React no demuestra el flujo funcional.

**Menores**

1. BFF, Eureka y Admin no contienen suites de pruebas automatizadas.
2. Persisten advertencias de Eureka cuando Billing se ejecuta fuera de Compose y de configuración de caché por defecto de Spring Cloud LoadBalancer en pruebas; el stack integrado debe evaluarse con servicios activos.

No se declara integración tributaria con el SII. Las boletas disponibles son comprobantes internos.

## Reevaluación con Docker Desktop activo (16-11-2026)

### Docker y red

- Docker Engine 29.5.2 respondió correctamente.
- Se validó `docker compose config --quiet` con valores temporales solo en el proceso y `docker compose config --services` listó 20 servicios. Ningún placeholder se escribió en `.env`.
- `.env` existe, pero solo 2 de las 12 variables requeridas están configuradas. Están vacías o faltan: `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`, `RABBITMQ_PASSWORD`, `JWT_SECRET`, `ADMIN_SERVER_PASSWORD`, `GRAFANA_ADMIN_PASSWORD`, `BUSINESSFLOW_SEED_ADMIN_USERNAME`, `BUSINESSFLOW_SEED_ADMIN_PASSWORD`, `BUSINESSFLOW_SEED_USER_USERNAME` y `BUSINESSFLOW_SEED_USER_PASSWORD`. No se imprimieron sus valores.
- Se recreó únicamente MySQL con las credenciales recuperadas en memoria de la configuración del contenedor preexistente. Se reutilizó el volumen `businessflow_mysql_data`; quedó `healthy` en `127.0.0.1:3311`. No se ejecutó `mysql-init`, Flyway ni ninguna escritura SQL.
- Una consulta de solo lectura confirmó conexión y tablas presentes: `businessflow` (8), `customer_db` (1), `billing_db` (3), `auth_db` (2) y `receipt_db` (2).
- Redis y RabbitMQ siguen detenidos. Redis tiene un volumen anónimo existente; RabbitMQ no conserva en la configuración del contenedor variables de credenciales utilizables. No se recrearon para evitar cambiar estado o credenciales sin los valores locales confirmados. Sus volúmenes no se borraron.
- Los servicios de aplicación y los otros servicios de infraestructura siguen detenidos. Los contenedores antiguos detenidos aún muestran bindings históricos `0.0.0.0`; no se iniciaron directamente. La configuración actual de Compose deja los servicios internos sin puertos host, limita BFF y herramientas a loopback y conserva Gateway en `8080:8080`. Al completar `.env`, usar `docker compose up` para que se apliquen las definiciones actuales; no ejecutar `docker start` sobre los contenedores antiguos.
- No se ejecutó `docker compose down`, `down -v` ni se eliminaron contenedores o volúmenes.

### Validación alcanzada y pendientes

| Funcionalidad | Prueba | Esperado | Obtenido | Estado / evidencia |
|---|---|---|---|---|
| Docker Engine | `docker info` | Engine disponible | 29.5.2 | Aprobado |
| Compose | `config --quiet` y `config --services` | YAML válido, 20 servicios | Válido, 20 | Aprobado; placeholders solo en proceso |
| MySQL | Reutilizar volumen y esperar healthcheck | Datos existentes, servicio sano | Healthy; volumen `businessflow_mysql_data`; puerto loopback 3311 | Aprobado |
| Esquemas MySQL | Consulta read-only a `INFORMATION_SCHEMA.TABLES` | Esquemas existentes accesibles | `businessflow` 8, `customer_db` 1, `billing_db` 3, `auth_db` 2, `receipt_db` 2 tablas | Aprobado |
| Configuración local | Revisar presencia de variables sin mostrar secretos | `.env` completo | `.env` existe; faltan 10 variables | Pendiente |
| Redis / RabbitMQ | Estado y conexión | Servicios activos, conexión funcional | Contenedores detenidos; Rabbit credenciales no disponibles para recreación segura | Pendiente |
| Gateway JWT | Pruebas unitarias de filtro | 401 token inválido; USER solo lectura; ADMIN escritura | 7 pruebas Maven aprobadas (incluye 4 casos unitarios de roles/filtro) | Aprobado en pruebas; HTTP integrado pendiente |
| Receipt | Pruebas de BillingIntegrationClient y Receipt API con H2 aislado | 404/502/503/504 correctamente diferenciados y persistencia JPA | 5 pruebas Maven aprobadas | Aprobado en pruebas; HTTP/MySQL con servicio actual pendiente |
| Login / cuentas | Login y perfil por Gateway | JWT real y roles existentes | No ejecutado; `auth_db` no tiene cuentas copiadas | Pendiente; no se modificaron datos |
| Flujo ERP | Cliente → producto/inventario → cotización → factura → boleta → dashboard | HTTP real por Gateway/BFF y datos persistidos | No ejecutado; faltan variables locales y servicios activos | Pendiente |
| Reinicio / eventos | Reiniciar servicios y comprobar DB/RabbitMQ | Persistencia y evento observable | No ejecutado | Pendiente |

El `.env` necesita que el usuario complete localmente las diez variables indicadas; no se solicitan sus valores en el chat. La reactivación de RabbitMQ y el login Auth deben esperar a que las credenciales locales y la estrategia de cuentas estén confirmadas. No se enviaron correos ni se intentó emisión ante el SII.

## Preparación de `.env` y Auth (16-11-2026, 17:27)

### Variables y comprobaciones

Se inspeccionaron `.env.example`, Compose y las propiedades Spring de Backend, Auth, Gateway, Customer, Catalog, Billing y Receipt. `.env.example` no contiene credenciales. `.env` permanece ignorado por Git.

| Variable | Estado |
|---|---|
| `DB_USERNAME` | Recuperada del contenedor MySQL existente y coincide con el usuario del archivo local |
| `DB_PASSWORD` | Recuperada sin rotación; conexión de solo lectura como usuario de aplicación validada |
| `MYSQL_ROOT_PASSWORD` | Recuperada sin rotación; conexión de solo lectura como root validada |
| `JWT_SECRET` | Recuperada de Auth/Gateway; valores idénticos y de longitud suficiente; Compose los propaga de forma idéntica |
| `ADMIN_SERVER_PASSWORD` | Generada localmente, aleatoria y compartida por los clientes/servidor Admin de Compose |
| `GRAFANA_ADMIN_PASSWORD` | Recuperada de la configuración local del contenedor existente; autenticación HTTP aún no probada |
| `BUSINESSFLOW_SEED_ADMIN_USERNAME/PASSWORD` | Credenciales locales nuevas configuradas para el usuario ADMIN de desarrollo |
| `BUSINESSFLOW_SEED_USER_USERNAME/PASSWORD` | Credenciales locales nuevas configuradas para el usuario USER de desarrollo |
| `RABBITMQ_USERNAME` | El valor local no coincide con un usuario existente en el broker; `businessflow` no está configurado allí |
| `RABBITMQ_PASSWORD` | Falta; no está en `.env` ni en la configuración inspeccionada de contenedores |

No se mostraron ni registraron valores secretos. `.env` tiene ahora 11 de 12 variables requeridas con valor. El usuario indicó que completará localmente `RABBITMQ_USERNAME` y `RABBITMQ_PASSWORD` y pidió esperar antes de continuar. Por eso no se recreó ni inició RabbitMQ. El arranque del stack queda bloqueado hasta validar esas credenciales existentes; no se debe asumir una contraseña por defecto ni sustituirla.

Compose se validó estructuralmente con `config --quiet`, la lista de 20 servicios y `ps -a`, usando para la interpolación faltante un valor temporal solo en ese proceso. Ese placeholder no está en `.env` y no se inició ningún servicio. Solo MySQL sigue ejecutándose; los 19 contenedores restantes están detenidos. Los contenedores antiguos detenidos conservan bindings históricos `0.0.0.0`; no usar `docker start`. La definición actual de Compose limita los servicios internos y debe aplicarse mediante Compose después de completar la configuración.

MySQL permanece `healthy`, usa `businessflow_mysql_data` y está publicado únicamente en `127.0.0.1:3311`. Se validaron `SELECT 1` como usuario de aplicación y root. No se cambió ninguna contraseña, no se recreó el volumen, no se ejecutó `mysql-init` ni se realizaron escrituras o migraciones.

### Inicialización de Auth

`auth_db` contiene `app_user` y `flyway_schema_history`; `app_user` tiene 0 filas. Flyway V1 crea el esquema compatible con `UserEntity` (`username` único, hash `password` y `roles`). La consulta fue de solo lectura. No se copiaron las dos cuentas preexistentes de `businessflow.app_user`.

El usuario autorizó la inicialización de cuentas nuevas de desarrollo. Al arrancar Auth con las credenciales locales configuradas, `DataSeeder` insertará un ADMIN y un USER solo si `app_user` sigue vacía; si ya hay usuarios, se salta la siembra. No se ha iniciado Auth ni se ha escrito en `auth_db`. La prueba posterior debe:

1. Comprobar `ddl-auto=validate`, Flyway y el health check de Auth.
2. Iniciar sesión con ambas credenciales leyendo `.env` localmente, sin imprimirlas, verificar firma JWT compartida con Gateway y consultar `/me`.
3. Confirmar que ADMIN puede escribir y USER solo leer por Gateway; comprobar 401 sin token y 403 en escrituras de USER.
4. No habilitar la siembra demo del Backend (`BUSINESSFLOW_SEED_DEMO_DATA_ENABLED=false`).

## Validación integrada actualizada (19-11-2026)

Esta sección supersede los estados históricos anteriores: Docker se reinició durante la sesión y el stack fue levantado de nuevo con `docker compose up -d`. No se borraron volúmenes, se ejecutó `down -v` ni se iniciaron los contenedores RabbitMQ históricos. La base de datos y el volumen RabbitMQ conservaron sus datos.

### Estado y cambios de integración

- `docker compose config --quiet` pasó y `docker compose config --services` contiene los 20 servicios.
- MySQL, Redis, RabbitMQ administrado por Compose, Eureka, Admin, Auth, Customer, Catalog, Billing, Receipt, Backend, Gateway y BFF terminaron `running/healthy`. `mysql-init` terminó con código 0, como corresponde a un inicializador de una sola ejecución.
- Se añadió en BFF `GET /api/invoices/{id}`, que reenvía la autorización al Gateway; la consulta de `FAC-00007` devuelve HTTP 200 con `customerId=3`.
- Las rutas de Auth, Billing, Receipt y Customer en Gateway usan Eureka/LoadBalancer (`lb://`). Al reiniciar Billing y Receipt cambiaron las IP de contenedor; Gateway mantuvo su proceso activo y las solicitudes volvieron a responder correctamente. Antes del cambio, el registro de Eureka podía dejar al Gateway usando una IP anterior.
- `.env` tiene todas las variables requeridas con valor y sigue excluido por `.gitignore`. Se revisó únicamente el estado por nombre; no se mostraron valores. No se encontraron archivos `.env` ni respaldos/dumps de datos en Git.
- El contenedor RabbitMQ Compose saludable usa el volumen persistente respaldado. `businessflow-rabbitmq` continúa detenido en estado `created`; `businessflow-rabbitmq-active` está detenido. No iniciar ninguno de esos contenedores históricos.
- Prometheus usa el endpoint nativo `http://rabbitmq:15692/metrics`. Después de reiniciar Prometheus, el target `job=rabbitmq` quedó `up` sin errores. El exporter HTTP legado puede seguir sin salud, pero ya no participa en el scraping de RabbitMQ.

### Matriz de verificación

| Funcionalidad | Prueba | Esperado | Obtenido | Estado / evidencia |
|---|---|---|---|---|
| Compose | `docker compose config --quiet` y listado de servicios | Configuración válida, 20 servicios | Válida, 20 | Aprobado |
| Calidad Java | `mvn --batch-mode -q test` en Backend y los nueve módulos Java | Pruebas sin fallos | 41 pruebas, 0 fallos, 0 errores, 0 omitidas | Aprobado |
| Frontend | `npm run build` en `frontend` | Build de producción correcto | Vite generó el bundle correctamente | Aprobado |
| Configuración local | Estado de variables requeridas y `git check-ignore .env` | Completa, secretos ignorados | Todas configuradas; `.env` ignorado | Aprobado |
| Salud de servicios | `docker compose ps -a` y healthchecks | Dependencias y servicios de aplicación saludables | 13 servicios núcleo saludables; `mysql-init` finalizó correctamente | Aprobado |
| Login / JWT | Login ADMIN y USER por BFF | HTTP 200 para ambos | HTTP 200 para ambos | Aprobado |
| Perfil / roles | `GET /api/auth/me` con USER | Perfil válido, rol USER | HTTP 200, rol `USER` | Aprobado |
| Protección Gateway | Solicitud sin token a `/api/customers` | HTTP 401 | HTTP 401 | Aprobado |
| Permisos | Lectura de clientes con USER; escritura con USER | Lectura permitida, escritura denegada | HTTP 200 y HTTP 403; ADMIN leyó clientes | Aprobado |
| Lecturas funcionales | ADMIN: clientes, productos, inventario, cotizaciones, facturas, boletas, dashboard por BFF | HTTP 200 | HTTP 200 en las siete áreas | Aprobado |
| Detalle de factura | `GET /api/invoices/7` por BFF | Factura persistida, JSON con `customerId` | HTTP 200, `FAC-00007`, `customerId=3` | Aprobado |
| Facturación concurrente | Cinco POST concurrentes, además de la primera factura | HTTP 201 y números únicos | Seis facturas `FAC-00001` a `FAC-00006`, sin duplicados | Aprobado |
| Persistencia Billing / Receipt | Reinicio controlado de servicios y consulta a MySQL/BFF | Registros disponibles después del reinicio | 7 facturas, 7 números distintos, 7 boletas y 7 IDs de factura distintos | Aprobado |
| Auth persistente | Reinicio de servicios/stack y conteo de `auth_db.app_user` | Cuentas conservadas | 2 usuarios conservados; ambos logins funcionales | Aprobado |
| Evento RabbitMQ | Factura `FAC-00007` y consulta de cola/boletas | Evento consumido, cola sin acumulación | 7 boletas; cola durable con 0 listos, 0 no confirmados y 1 consumidor | Aprobado |
| Customer e inventario QA | Conteos MySQL después del reinicio | Datos de prueba conservados | 1 cliente QA en Customer y 2 artículos QA en Backend | Aprobado; datos QA no eliminados |
| Exporter RabbitMQ | Endpoint nativo de Prometheus y API de RabbitMQ | Métricas disponibles | Endpoint nativo `rabbitmq:15692` responde 200; el exporter externo conserva 401 de API | Aprobado mediante endpoint nativo |

Las lecturas de endpoints se hicieron mediante BFF con JWT ADMIN. Se confirmó además la lectura de clientes como USER y se rechazó explícitamente una escritura como USER; no se deshabilitó Spring Security.

### Bloqueos y límites antes del PR

- **Importante — exposición de Gateway:** el puerto 8080 sigue publicado en `0.0.0.0` para el entorno de desarrollo. No usar esa publicación directamente en producción: limitarla mediante firewall, proxy TLS y controles de red.
- **Menor — exporter externo RabbitMQ:** el contenedor `rabbitmq-exporter` conserva el bloqueo 401 ante la API de administración. Prometheus usa el endpoint nativo autenticado por red `rabbitmq:15692`, ya comprobado con HTTP 200. Se creó `businessflow-monitor` solo para la API, sin elevar `businessflow-app`.
- **Menor — SMTP:** Receipt puede emitir advertencias del health indicator SMTP por configuración vacía. No se enviaron correos.
- No se probó emisión tributaria ni integración con el SII; las boletas verificadas son comprobantes internos.
- Se conserva un registro QA legado en `businessflow.customer_entity`, además de los datos QA listados arriba. No se borraron filas durante las pruebas.

**Recomendación:** los flujos principales, JWT, persistencia y facturación con eventos están verificados en el stack local; la integración queda técnicamente demostrada para revisión de PR. Antes de declarar el monitoreo completo, resolver el exporter con un usuario dedicado. Mantener el acceso público a Gateway limitado al entorno de desarrollo. La rama sigue siendo `feature/billing-customer-integration`; no se hizo commit, push ni merge.

Receipt tiene entidad/repositorio JPA y migración Flyway V1 en MySQL (`receipt_db`); la tabla existente no se modificó durante esta fase. Su arranque depende de que RabbitMQ esté configurado y saludable.

### Bloqueo y próximo paso

**Pendiente:** el usuario debe definir cómo recuperar acceso a RabbitMQ; no se deben adivinar credenciales. Después se debe validar Compose con el `.env` real, comprobar RabbitMQ/Redis y arrancar servicios en orden. Hasta entonces no se inicia Auth ni el stack completo y no se ejecutan pruebas HTTP integradas.

## Inventario seguro de RabbitMQ (16-11-2026, 17:46)

Se examinó el volumen existente `aaea494b721dfcd8d0848bb2136b6069f35540e7c794817bc3d1f0a33f4cc263`, incluyendo los ficheros Mnesia del nodo `rabbit@d0b03a858061`. Para consultar el estado se inició temporalmente la misma imagen, con el mismo hostname y ese volumen, pero sin red ni puertos publicados. El contenedor original `businessflow-rabbitmq` no se inició, eliminó ni recreó; el inspector temporal se detuvo y retiró automáticamente. No se modificaron usuarios, permisos, topología ni mensajes.

| Recurso | Estado observado |
|---|---|
| Vhost | `/` |
| Usuarios | Solo `guest` (administrador); no existe `businessflow` |
| Permisos actuales | `guest` conserva `configure/write/read = .*` en `/` |
| Cola durable | `receipt.invoice.created.queue`, 0 mensajes, 0 consumidores |
| Exchanges durables | `billing-events`, `receipt-events` y exchanges AMQP predeterminados |
| Binding de aplicación | `billing-events` → `receipt.invoice.created.queue`, routing key `invoice.created` |
| Binding default | Exchange default → `receipt.invoice.created.queue` |
| Credencial previa | No recuperable: `.env` no contiene contraseña y los contenedores de aplicación no conservan variables de usuario/contraseña RabbitMQ |

El nombre `businessflow` de `.env` no es válido en el estado actual porque ese usuario no existe. No fue posible comprobar una contraseña anterior; los hashes internos de RabbitMQ no permiten recuperar la contraseña en texto claro. Tampoco se asumió que `RABBITMQ_DEFAULT_USER/PASS` cambiaría el usuario de una base Mnesia ya inicializada: esas variables no alteran automáticamente usuarios existentes.

`docker compose config --quiet` con el `.env` actual falla como se esperaba porque falta `RABBITMQ_PASSWORD`. No se usó un placeholder en el archivo ni se inició Compose.

### Procedimiento propuesto — requiere autorización

Para no cambiar el usuario `guest`, el volumen, los mensajes ni la topología existente, se propone una operación aditiva:

1. Añadir un usuario de aplicación nuevo con nombre distinto de `guest` y `businessflow`, y contraseña aleatoria generada y guardada solo en `.env`.
2. Concederle en `/` permisos limitados a `billing-events`, `receipt-events` y `receipt.invoice.created.queue`: configurar/publicar en esos recursos y consumir de la cola de boletas. No modificar permisos de `guest`.
3. Comprobar la autenticación del usuario nuevo y guardar en `.env` el mismo usuario/contraseña que utilizarán Billing, Receipt y los exporters.
4. Verificar de nuevo que la lista de usuarios, exchanges, bindings y colas preexistentes permanece intacta y que el conteo de mensajes no disminuye.

En el momento de este inventario todavía no se había ejecutado `add_user` ni `set_permissions`. Después, el usuario autorizó explícitamente la operación aditiva documentada abajo.

### Resultado tras autorización explícita

- Se generó una contraseña aleatoria local y se guardó junto con `RABBITMQ_USERNAME=businessflow-app` únicamente en `.env`; el valor no se mostró.
- Sobre el mismo volumen y con el broker aislado, se añadió `businessflow-app` (sin tag administrativo). Se aplicaron permisos en `/`: `configure` solo para `billing-events`, `receipt-events` y `receipt.invoice.created.queue`; `write` solo para los dos exchanges de aplicación; `read` solo para la cola.
- `rabbitmqctl authenticate_user` confirmó la credencial nueva. El usuario `guest` y sus permisos `.*` no cambiaron.
- Se compararon antes/después colas, exchanges, bindings y permisos de `guest`: permanecieron idénticos. `receipt.invoice.created.queue` continúa durable con 0 mensajes y el binding `invoice.created` se conserva.
- El contenedor original sigue `exited`, conserva su ID y monta el volumen original. El proceso de inspección fue temporal, sin red ni puertos; se retiró al terminar. No se eliminó ni recreó el contenedor original ni se borró ningún volumen.
- `.env` tiene ahora las 12 variables requeridas. `docker compose config --quiet` pasó con el `.env` real; `docker compose config --services` mostró 20 servicios; `docker compose ps -a` confirmó que solo MySQL está activo (`healthy`). El resto, incluido RabbitMQ, sigue detenido.
- La prueba de autenticación se ejecutó dentro del broker aislado; todavía no hay prueba TCP desde los microservicios porque el contenedor de servicio continúa detenido.

En ese momento quedaba pendiente iniciar RabbitMQ porque el contenedor original conserva bindings históricos `0.0.0.0:5672/15672`; esa limitación se resolvió después con el contenedor alternativo descrito a continuación, sin iniciar ni eliminar el original.

## Conectividad RabbitMQ con contenedor alternativo autorizado (16-11-2026)

El usuario autorizó mantener intacto el contenedor original y arrancar otro sobre el mismo volumen. Se creó `businessflow-rabbitmq-active` con la misma imagen y hostname de Mnesia, alias de red `rabbitmq` en `businessflow_default`, sin reemplazar el contenedor original. El volumen existente se montó directamente; los puertos se publican solo en `127.0.0.1:5672` y `127.0.0.1:15672`.

| Comprobación | Resultado |
|---|---|
| Salud del broker alternativo | `healthy`; RabbitMQ confirmó que el nodo está completamente iniciado |
| Usuario `businessflow-app` | Autenticación aprobada con la contraseña guardada solo en `.env` |
| Permisos nuevos | Configure limitado a exchanges/cola de BusinessFlow; write a exchanges; read solo a la cola |
| Usuario `guest` | Sigue presente con tag administrador y sus permisos originales `.*` sin cambios |
| Cola durable | `receipt.invoice.created.queue` preservada; 0 mensajes, 0 consumidores |
| Exchanges y binding | `billing-events`, `receipt-events` y binding `invoice.created` preservados |
| Puertos host | TCP comprobado en ambos puertos; publicaciones solo loopback |
| DNS de red Compose | Un contenedor conectado a `businessflow_default` resolvió `rabbitmq` al contenedor alternativo |
| Contenedor original | Continúa `exited`, mismo ID y mismo volumen; no fue eliminado ni iniciado |
| Compose | `config --quiet` aprobado; 20 servicios |
| `.env` | 12/12 variables requeridas con valor; permanece ignorado por Git |

El contenedor alternativo se inició con Docker directamente y no está gestionado por el servicio `rabbitmq` de Compose. Por eso `docker compose ps -a` seguirá mostrando el contenedor original detenido; `docker ps` muestra el alternativo activo. MySQL también sigue `healthy`. No se iniciaron los demás servicios ni se validó todavía comunicación desde Billing/Receipt: las pruebas de publicación/consumo y de flujo ERP quedan pendientes hasta levantar los microservicios con las versiones actuales.

No se ejecutó `docker compose down`, no se borró ni recreó ningún volumen y no se imprimieron secretos. La rama sigue sin commit, push ni merge.

## Normalización de RabbitMQ para Compose (16-11-2026, 18:37)

### Estado observado

- `businessflow-rabbitmq-active`: `running/healthy`, imagen `rabbitmq:3-management`, hostname de nodo `d0b03a858061`, alias de red `rabbitmq` en `businessflow_default` y puertos de host limitados a `127.0.0.1:5672` y `127.0.0.1:15672`.
- `businessflow-rabbitmq`: `exited`, mismo hostname de nodo, alias histórico `rabbitmq` y nombre de contenedor `businessflow-rabbitmq`; su configuración antigua tiene bindings de host sin IP explícita. No se inició ni eliminó.
- Ambos contenedores refieren el volumen anónimo existente `aaea494b721dfcd8d0848bb2136b6069f35540e7c794817bc3d1f0a33f4cc263` en `/var/lib/rabbitmq`. De todos los contenedores encontrados, solo el alternativo está montando el volumen en ejecución; el original está detenido.
- El servicio `rabbitmq` actual de Compose no declara volumen de datos ni el hostname de Mnesia; declara `container_name: businessflow-rabbitmq`, que colisiona con el contenedor original. No se inició Compose porque montaría un volumen anónimo nuevo y podría competir por el hostname/nombre. `docker compose config --quiet` pasa y lista 20 servicios, pero eso no normaliza aún la ejecución.
- `.env` permanece ignorado por Git, tiene configuradas las credenciales de `businessflow-app`; no se mostraron secretos.

### Respaldo verificable ya realizado

Se exportaron las definiciones RabbitMQ actuales a un archivo fuera del repositorio en `C:\Users\PC\businessflow-backups\rabbitmq-normalization-20261116-183757\rabbitmq-definitions.json`. El SHA-256 se verificó contra el archivo después de escribirlo y la ACL del directorio se restringió a la identidad local actual. El contenido (que puede incluir datos sensibles de usuarios/configuración) no se imprimió. Este respaldo cubre definiciones, usuarios y permisos, **no los mensajes ni el estado de archivos Mnesia**.

### Plan seguro propuesto; esperando autorización

Para transferir la administración a Compose sin eliminar ninguno de los dos contenedores:

1. Detener `businessflow-rabbitmq-active` (requiere autorización explícita y asegura que solo un proceso use Mnesia).
2. Con todos los procesos RabbitMQ detenidos, archivar el volumen completo usando un contenedor auxiliar de solo lectura y verificar tamaño/hash; no borrar el volumen ni los contenedores.
3. Cambiar Compose para montar el volumen existente como `external` con su nombre exacto y usar un `container_name` nuevo que no choque con `businessflow-rabbitmq` ni `businessflow-rabbitmq-active`; preservar el hostname del nodo y el alias de red `rabbitmq`.
4. Iniciar exclusivamente el servicio `rabbitmq` de Compose sobre ese volumen, validar salud, usuario `businessflow-app`, topología y puertos loopback. Mantener los dos contenedores históricos detenidos.

El paso 1 detiene el broker alternativo y el paso 3 cambia el montaje/administración del servicio. **No se han realizado**: la solicitud de la sesión exige autorización antes de detener el broker alternativo o alterar la configuración persistente. El contenedor alternativo continúa saludable y el original permanece detenido hasta recibir esa aprobación.

### Transición ejecutada con autorización (18:37–18:40)

El usuario autorizó detener el alternativo, respaldar el volumen y normalizar Compose. Se completó lo siguiente:

- Se detuvo `businessflow-rabbitmq-active`; antes del respaldo se confirmó que no quedara ningún contenedor en ejecución montando el volumen.
- Se creó un archivo completo `rabbitmq-mnesia-volume.tar.gz` con montaje de origen solo lectura, mientras ambos brokers estaban detenidos. El SHA-256 se verificó contra su archivo sidecar. El respaldo de definiciones también volvió a verificarse. Los archivos están fuera del repositorio en `C:\Users\PC\businessflow-backups\rabbitmq-normalization-20261116-183757`; no se imprimió su contenido.
- `docker-compose.yml` ahora declara el volumen RabbitMQ existente como externo por su nombre exacto, fija el hostname Mnesia `d0b03a858061` y usa el nombre administrado `businessflow-rabbitmq-compose`, sin cambiar usuarios/permisos persistidos.
- Se inició RabbitMQ solo mediante `docker compose up -d --no-deps rabbitmq`. Quedó `healthy`, resoluble como `rabbitmq`, autenticó `businessflow-app`, mantuvo `guest`, la cola durable, los exchanges y el binding. El volumen conserva 0 mensajes en la cola.
- Los puertos de host siguen limitados a `127.0.0.1:5672` y `127.0.0.1:15672`. `docker compose config --quiet` valida y lista 20 servicios. MySQL y RabbitMQ Compose son los únicos servicios del stack activos; aún no se han iniciado Redis ni microservicios.

**Incidente de transición:** durante `docker compose up`, Compose detectó el contenedor original como una instancia obsoleta del servicio y lo recreó, aunque el nombre de contenedor del servicio se cambió. No se eliminó el volumen ni se inició otro broker; los datos quedaron en el volumen y el alternativo estaba detenido. Se recreó el nombre/contenedor `businessflow-rabbitmq` en estado `created` (detenido), con la misma imagen, hostname, volumen, red y bindings históricos sin IP específica (todas las interfaces). Su ID es nuevo: no se pudo preservar el ID anterior. El broker efectivo único es `businessflow-rabbitmq-compose`; no ejecutar `docker start businessflow-rabbitmq`.

El contenedor original recreado está detenido y el alternativo está detenido; ambos apuntan al mismo volumen, pero únicamente `businessflow-rabbitmq-compose` lo monta en ejecución. No ejecutar operaciones de inicio, backup o Compose que puedan arrancar los contenedores detenidos sobre el volumen.

## Nota de vigencia del reporte (19-11-2026)

La sección **“Validación integrada actualizada (19-11-2026)”** contiene los resultados vigentes y supersede las descripciones anteriores que indican que el stack no estaba iniciado, que las credenciales RabbitMQ faltaban o que la transición a Compose estaba pendiente. Estado al cierre de esta revisión: Compose válido con 20 servicios; servicios núcleo saludables; pruebas Java 41/41 y frontend correctos; autenticación, permisos, lecturas por BFF, factura individual, secuencia, eventos RabbitMQ y persistencia tras reinicios comprobados. El exporter RabbitMQ y la exposición de Gateway en todas las interfaces permanecen como límites documentados. No se hizo commit, push ni merge.

## Validación final ERP (19-11-2026, 16:05–16:30)

### Estado Docker y reconstrucción

- Docker Compose declara exactamente 20 servicios y `docker compose config --quiet` pasa.
- Solo `businessflow-rabbitmq-compose` está ejecutando RabbitMQ; `businessflow-rabbitmq-active` está detenido y `businessflow-rabbitmq` está creado pero detenido. No se inició ningún broker alternativo ni se escribió sobre dos brokers simultáneamente.
- Los volúmenes MySQL `businessflow_mysql_data` y RabbitMQ `aaea494b721dfcd8d0848bb2136b6069f35540e7c794817bc3d1f0a33f4cc263` permanecen existentes.
- Todas las variables requeridas de `.env` están configuradas y el archivo sigue ignorado por Git. No se imprimieron secretos.
- Se recompilaron y desplegaron selectivamente Gateway y BFF. Ambos quedaron `running/healthy`.
- RabbitMQ, MySQL, Redis, Eureka, Admin, Auth, Customer, Catalog, Billing, Receipt, Backend, Gateway y BFF quedaron saludables.

### Matriz final

| Funcionalidad | Prueba realizada | Resultado obtenido | Estado |
|---|---|---|---|
| Login ADMIN/USER | Login por BFF | HTTP 200 para ambos | Aprobado |
| JWT y perfil USER | `/api/auth/me` con USER | HTTP 200, rol USER | Aprobado |
| Protección 401 | `/api/customers` sin token e con token inválido | HTTP 401 en ambos casos | Aprobado |
| Permisos USER | Lectura y escritura de clientes | Lectura HTTP 200; escritura HTTP 403 | Aprobado |
| Clientes | Creación y consulta por Customer/Gateway | Cliente QA creado con ID 4; lectura HTTP 200 | Aprobado |
| Productos | Lectura por BFF/Gateway | HTTP 200 | Aprobado |
| Inventario | Creación y lectura por Gateway/BFF | Creación HTTP 201; lectura HTTP 200 | Aprobado |
| Cotizaciones | Creación y lectura por BFF | Creación HTTP 201; lectura HTTP 200 | Aprobado |
| Facturas | Creación, detalle y consulta por BFF/Gateway | HTTP 201/200; factura `FAC-00012` persistida para `customerId=4` | Aprobado |
| Numeración concurrente | Cinco POST paralelos con cliente y token válidos | HTTP 201 en los cinco; cinco números únicos `FAC-00008` a `FAC-00012` | Aprobado |
| Boletas | Consulta posterior a eventos RabbitMQ | HTTP 200; 12 boletas persistidas al cierre de la prueba | Aprobado |
| Dashboard | Lectura por BFF | HTTP 200 | Aprobado |
| RabbitMQ | Cola, consumidor y eventos concurrentes | Cola durable, 0 listos, 0 no confirmados, 1 consumidor | Aprobado |
| Prometheus RabbitMQ | Target nativo `rabbitmq:15692/metrics` | Target `up`, sin errores | Aprobado |
| Persistencia Auth | Reinicio de Auth y nuevo login | 2 usuarios conservados; login HTTP 200 | Aprobado |
| Persistencia Billing/Receipt | Reinicio de ambos servicios y consultas HTTP | Factura y 12 boletas disponibles; detalles HTTP 200 | Aprobado |
| Persistencia Customer | Reinicio y consulta directa de ID 4 | Cliente QA disponible con HTTP 200 | Aprobado |
| Calidad Java | Maven test en los diez módulos Java | Todos los módulos finalizaron correctamente; suite previa consolidada 41 pruebas sin fallos | Aprobado |
| Calidad frontend | Build Vite producción | Build correcto | Aprobado |
| Migraciones/MySQL | Validación tras reinicios | MySQL healthy; 12 facturas, 12 boletas y 2 usuarios Auth conservados | Aprobado |

### Evidencia adicional

- Los resultados concurrentes devolvieron los números `FAC-00008`, `FAC-00009`, `FAC-00010`, `FAC-00011` y `FAC-00012`; los cinco fueron distintos.
- Reiniciar Billing, Receipt y Auth conservó los datos y no produjo conflicto con RabbitMQ.
- El conteo posterior confirmó 12 facturas, 12 boletas, 12 relaciones distintas de factura en Receipt y 2 usuarios en Auth.
- El endpoint nativo de Prometheus quedó `up` y sin `lastError`.
- Los datos QA creados permanecen intencionalmente en las bases; no se eliminaron ni se modificaron registros preexistentes.

### Pendientes y evaluación para PR

- `rabbitmq-exporter` legado permanece `unhealthy`, pero ya no bloquea la observabilidad; Prometheus usa el endpoint nativo y fue comprobado.
- Gateway sigue publicado en `0.0.0.0:8080`, apropiado solo para desarrollo. Debe aplicarse proxy TLS/firewall o enlazarlo a una red/control local en producción.
- No se ejecutaron integraciones tributarias externas ni envío de correo real.
- No se hicieron commit, push ni merge.

**Evaluación:** `feature/billing-customer-integration` está **técnicamente preparada para abrir o actualizar el Pull Request** hacia `main`, con integración funcional y persistencia comprobadas. Se recomienda mantener el bloque del puerto Gateway y el exporter legado como pendientes menores/post-merge, si el equipo acepta el diseño de observabilidad nativa vigente.

## Preparación final para Pull Request (19-11-2026)

### Verificación Git

- Rama actual: `feature/billing-customer-integration`.
- Se crearon seis commits locales durante esta preparación; no se hizo push, merge ni despliegue.
- `main...HEAD` muestra 0 commits detrás y 19 adelante tras incluir este commit documental. El dry-run previo de integración no mostró conflictos; volver a comprobarlo antes de publicar si `main` avanza.
- `.env` y `.env.*` continúan excluidos por `.gitignore`. No se incluyeron secretos, respaldos SQL, dumps, logs, archivos temporales ni artefactos compilados.
- `docker-compose.debug.yml` se incluye como override opcional de diagnóstico y publica los puertos directos únicamente en `127.0.0.1`.

### Migraciones y correcciones

- Backend conserva Flyway V1 y V2 aditivo; Auth conserva V1; Billing conserva V1/V2 para secuencia persistente e índice único; Receipt conserva V1.
- Las entidades y migraciones se mantienen aditivas; no se ejecutaron migraciones destructivas ni borrado de datos.
- Gateway valida JWT/roles y descubre rutas mediante Eureka/LoadBalancer; BFF incluye detalle individual de factura y conserva estados HTTP downstream.
- Auth y Receipt usan persistencia MySQL; Hibernate valida los esquemas.

### Calidad repetida

- `docker compose config --quiet`: aprobado; 20 servicios.
- Maven: 41 pruebas reportadas, 0 fallos. En esta sesión volvieron a pasar Backend (19), Auth (2) y Gateway (7).
- BFF: `mvn test` terminó en BUILD SUCCESS; no tiene pruebas Surefire.
- Frontend: `npm run build` produjo el bundle Vite correctamente.
- `node --check scripts/dev.js`, `git diff --cached --check` y validación Compose: correctos.

### Riesgos de despliegue

- Gateway sigue publicado en todas las interfaces; limitarlo con firewall/proxy TLS fuera de desarrollo.
- El exporter RabbitMQ externo sigue sin salud, mientras la observabilidad nativa es funcional.
- Los datos QA creados durante las pruebas permanecen en las bases y no deben interpretarse como datos de producción.
- SMTP no fue probado con envío real.
- No se probó integración tributaria externa.

**Veredicto: LISTO PARA PR.**

Evidencia: seis commits locales revisados, 20 servicios Compose válidos, pruebas Maven y build React aprobados, flujos HTTP y persistencia validados, sin secretos o respaldos rastreados. Los commits siguen solo en la rama local; falta revisarlos antes de cualquier push. El veredicto no autoriza merge ni despliegue.
