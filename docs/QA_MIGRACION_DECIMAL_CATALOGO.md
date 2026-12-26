# Etapa 3: catálogo, inventario y cotizaciones
Migración Backend V15: product_entity.price, inventory_item_entity.price y quotation_entity.total pasan de DOUBLE a DECIMAL(19,4) NULL. Se preservan los NULL históricos y los importes originales representables, incluso valores negativos históricos (nuevas escrituras no los aceptan). Los tres campos se inspeccionan antes de cualquier ALTER. Los snapshots unit_price/quoted_total y las relaciones no se reescriben. Ventas ya utiliza DECIMAL(19,4).
 
- BigDecimal en entidades, contratos HTTP, validación de precio, cotización, venta y puente de facturación; se elimina la barrera transitoria DOUBLE de origen de venta solamente porque Billing y Receipt ya migraron.
- Precio no negativo y hasta cuatro decimales, límite 999999999999999.9999. Cantidad por precio debe caber en DECIMAL(19,4). Las cadenas exactas acompañan a los números JSON para evitar pérdida en navegador; BFF conserva el JSON original en estas rutas.
- El catálogo y las cotizaciones guardan precios; no se sobreescribe precio de inventario ni se descuenta stock hasta confirmar. Los reportes de ventas suman importes exactos y muestran las cadenas.
- QA_CATALOG_DECIMAL_MIGRATION: MySQL desechable V14→V15; datos históricos, nulos, inventario, snapshots y relación conservados; caso incompatible en la última columna bloquea las tres DDL.
- QA_CATALOG_DECIMAL_RUNTIME: máximo completo en catálogo e inventario, rechazo de exceso/quinta decimal, cotización y venta con snapshot, stock descontado una vez, total del reporte conciliado, factura de la venta y boleta RabbitMQ.
- QA_CATALOG_DECIMAL_UI: edición real con coma decimal y lectura literal en MySQL; se restaura el fixture; no se envían documentos reales.
 
## Antes de una actualización real
Detener todos los escritores, respaldar y ensayar restauración de los esquemas, verificar todos los importes legados y migrar en ventana coordinada con Billing V7 y Receipt V2. MySQL DDL tiene commits implícitos; el preflight evita redondeos pero no garantiza atomicidad de tres ALTER si hay una falla física. Si falla, detener, conservar evidencia, restaurar respaldo verificado; nunca reparar Flyway o aplicar manualmente sin conciliación. No mezclar versiones antiguas que escriben DOUBLE. La tabla legado invoice_entity del backend no es la fuente de facturación (Billing es autoridad); no se cambia en esta etapa.
 
No se modifica main, bases reales ni SII. Los marcadores se consideran aprobados únicamente cuando los workflows del commit final los confirmen.
