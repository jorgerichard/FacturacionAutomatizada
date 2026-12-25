# SCRUM-32 / HU06 — cotización a venta

Antes: cotización multiplicaba cantidad por 100.000 sin leer catálogo, entrada de producto en texto libre, sin navegación ni vínculo de orden.

Ahora: producto por ID, nombre/SKU y precio de catálogo guardados como snapshot DECIMAL(19,4); cantidad entera positiva. `total` histórico se conserva; para nuevas cotizaciones la API usa `quoted_total` autoritativo. No se reconstruyen ni convierten registros históricos sin snapshot.
Conversión explícita ADMIN crea una única venta Borrador, conserva precio/cantidad/nombre/SKU cotizados incluso si cambia precio catálogo. Lock de la cotización y FK/unique de `sales_order_entity.quotation_id` impiden duplicidad. SKU obsoleto se rechaza. No se toca inventario hasta confirmación de venta; no emisión, pago, correo, boleta o SII.
Cliente se conserva como nombre de la cotización, como ventas directas; identidad canónica Customer Service / customer_id se resuelve en emisión explícita de factura, no se afirma FK entre esquemas. Cotizaciones históricas pueden contener montos no verificados y se muestran sin acción de conversión. Precio y cantidades se validan en servidor.

Migraciones V10 y V11 añaden relaciones físicas locales, columnas nuevas nullable y no infieren ni modifican relaciones antiguas. Aplicar únicamente tras preflight y respaldo de base destino. Pruebas `QA_M4_QUOTATION` (MySQL sintético BFF/Gateway: rol, precio, cuatro conversiones, persistencia, stock confirmado una vez, historial) y `QA_M4_UI` (navegación y conversiones desde frontend) con CI de regresión. No es aprobación formal Jira ni implementación de reportes comerciales completos; cliente canónico, conciliación de informes y aceptación del responsable pendientes.
