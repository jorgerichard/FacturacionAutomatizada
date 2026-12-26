# Ciclo de vida e identidad del cliente

## Hallazgo
El DELETE anterior eliminaba físicamente al cliente de customer_db, aunque sus cotizaciones, ventas, facturas o boletas conservasen el ID en otros servicios. El cambio de RUT permitía reasignar ese ID a otra identidad. Una comprobación previa de referencias en servicios independientes no garantiza exclusión de carreras entre bases.

## Solución
- Migración V2 en customer_db agrega active NOT NULL DEFAULT TRUE. No borra ni reidentifica datos, IDs o RUT existentes.
- DELETE se convierte en archivo reversible y responde 204. PUT /api/customers/{id}/active recibe un booleano y permite archivar/reactivar con el mismo ID. ADMIN solamente por Gateway, consulta preservada para USER.
- RUT canónico identifica al registro: cambios a otra identidad devuelven 409; el mismo RUT con distinto formato puede normalizarse. Nombre y correo permanecen editables. RUT histórico inválido requiere conciliación.
- El cliente archivado permanece visible en listados, reportes, consultas por ID, facturas/boletas históricas y envíos explícitos de documentos; los contadores existentes incluyen el total de registrados.
- Nuevas cotizaciones, órdenes directas y facturas directas (incluida edición) rechazan archivados; la conversión de cotización no convertida requiere reactivar. Una venta ya registrada con cliente canónico puede completar su facturación y sus reintentos; una venta histórica sin ID exige un cliente activo. No se anulan pagos ni compromisos históricos por archivar.
- La UI ofrece Archivar/Reactivar y excluye archivados de selectores de nuevas operaciones; mantiene filtros de reportes. Servicio de Cliente serializa cambios de perfil y activación con bloqueo de fila. La disponibilidad se verifica al consultar la identidad para crear; no pretende ser una transacción distribuida ni impedir que una operación ya iniciada termine.
- Ninguna base real, main, emisión SII ni producción se modifica.

## Pruebas
Migración H2 de esquema previo; MySQL synthetic: identidad RUT, DELETE conserva fila, duplicado, roles, nuevo documento/venta/cotización rechazados, histórico consultable, reactivación, emisión posterior. Navegador: archivar/reactivar y consultar estado. CI por SHA y regresión de boletas y facturas.
