# Auditoría M3 — datos maestros (SCRUM-31)

Alcance: MVP de una empresa, rama feature, entornos sintéticos. Sin modificación de datos locales o producción ni aprobación Jira.

## Contrato evaluado
- Customer Service: nombre y correo acotados; RUT chileno con dígito verificador, formato canónico sin puntos; detectar conflicto con RUT histórico puntuado o nuevo; la restricción única existente resuelve nuevas escrituras concurrentes. La lectura histórica no reescribe datos.
- Backend catálogo: modificación de productos con nombre/SKU no vacío y precio finito no negativo; SKU único dentro de catálogo.
- Backend inventario: alta de stock entero no negativo, precio válido y SKU único dentro de inventario; movimientos mantienen sus guardas existentes.
- Gateway/BFF: lectura USER y ADMIN; mutación ADMIN solamente. Customer Service no expone puerto en Compose base: se prueba el límite Gateway, no se certifica defensa interna.
- V8 y V9 son índices únicos separados y no eliminan ni fusionan filas. SKU común entre catálogo e inventario es válido. Índices usan la collation de cada columna MySQL; NULL histórico no se normaliza.

## Preflight obligatorio antes de actualizar una base existente

Ejecutar en modo lectura, obtener respaldo probado y resolver los conflictos con el responsable. No aplicar migraciones si aparecen duplicados o datos inválidos. No eliminar filas automáticamente (pueden existir referencias de ventas/cancelaciones).

```sql
SELECT sku, COUNT(*) AS total FROM businessflow.product_entity
WHERE sku IS NOT NULL GROUP BY sku HAVING COUNT(*) > 1;
SELECT sku, COUNT(*) AS total FROM businessflow.inventory_item_entity
WHERE sku IS NOT NULL GROUP BY sku HAVING COUNT(*) > 1;
SELECT id FROM businessflow.product_entity
WHERE sku IS NULL OR TRIM(sku)='' OR BINARY sku<>BINARY TRIM(sku) OR name IS NULL OR TRIM(name)='' OR price IS NULL OR price<0;
SELECT id FROM businessflow.inventory_item_entity
WHERE sku IS NULL OR TRIM(sku)='' OR BINARY sku<>BINARY TRIM(sku) OR stock IS NULL OR stock<0 OR price IS NULL OR price<0;
SELECT UPPER(REPLACE(REPLACE(rut,'.',''),'-','')) AS rut_normalizado, COUNT(*) AS total
FROM customer_db.customers GROUP BY rut_normalizado HAVING COUNT(*)>1;
```

Los índices pueden rechazar una migración si el inventario histórico contiene duplicados. No se autoriza cambiar volumen, reparar Flyway o hacer rollback de datos reales sin revisar el resultado. V8/V9 separados para evitar un único archivo con DDL parcialmente aplicado. Conservar relación comercial por identificadores y SKU; falta conciliación de cambios de SKU, orfandad entre tablas, precisión monetaria y permisos internos por servicio. El modelo multitenant está fuera del MVP Jira.

## Evidencia
`BusinessFlow master data M3` ejecuta pruebas HTTP BFF/Gateway y SQL en MySQL aislado con correo deshabilitado. Comprueba negativos, RUT, conflictos, concurrencia, roles y persistencia. El flujo E2E de venta/factura/boleta se valida en la CI integral existente. La aprobación de M3 por el responsable permanece pendiente hasta revisión de los resultados y del esquema de destino.

## Relaciones producto, venta y stock (segunda revisión)

El SKU del catálogo se puede corregir cuando no está vinculado a inventario ni ventas. Se bloquea el cambio cuando el identificador o SKU ya participa en órdenes o stock; la creación de venta y modificación de producto se serializan sobre el mismo producto. Confirmar borrador compara el SKU histórico con el catálogo vigente y rechaza discrepancias sin descontar. No se reescriben ventas históricas ni cancelaciones; la relación inventario-producto sigue siendo lógica, no FK. La conciliación de altas de inventario y una futura clave foránea requieren especificar el modelo maestro antes de cambiarlo.

Consultas de lectura antes de migrar datos históricos:

```sql
SELECT s.id AS sale_id, s.product_id FROM businessflow.sales_order_entity s LEFT JOIN businessflow.product_entity p ON p.id=s.product_id WHERE p.id IS NULL;
SELECT s.id AS sale_id FROM businessflow.sales_order_entity s JOIN businessflow.product_entity p ON p.id=s.product_id WHERE s.status='Borrador' AND NOT (BINARY s.product_sku <=> BINARY p.sku);
SELECT s.id AS sale_id, s.stock_item_id FROM businessflow.sales_order_entity s LEFT JOIN businessflow.inventory_item_entity i ON i.id=s.stock_item_id WHERE s.inventory_applied=1 AND s.cancellation_guard_enabled=1 AND (i.id IS NULL OR NOT (BINARY s.product_sku <=> BINARY i.sku));
```
