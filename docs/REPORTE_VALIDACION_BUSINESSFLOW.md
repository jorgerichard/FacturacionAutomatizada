# Reporte de validación de BusinessFlow

**Fecha:** 2026-11-09

**Alcance:** validación de Docker/MySQL local, respaldos, comparación de esquemas, una migración aditiva autorizada y pruebas HTTP limitadas. No se inició el stack completo ni se modificaron datos existentes.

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
