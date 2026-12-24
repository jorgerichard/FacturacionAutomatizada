# Auditoría DTE: fase laboratorio, 24/12/2026

## Estado probado y límites

- El repositorio funcional de Ventas/Facturación se encuentra en PR #3 draft, referencia 508de94. El laboratorio DTE es una rama separada, `feature/dte-adapter-lab`. Esta rama partía de un punto anterior (17 commits por detrás antes de esta mejora); no reemplaza el código comercial ni debe fusionarse a ciegas.
- No existe aún un cliente AppDTE operativo en el repositorio BusinessFlow, ni ruta de Gateway, ni contenedor de producción. El laboratorio no se registra en Eureka, no lee clientes, ventas ni documentos reales, y no tiene salida de red o credenciales de proveedor. Es una prueba de contrato propio.
- El código inicial guardaba las referencias en memoria, lo que impedía consultarlas tras reiniciar. Se sustituye ese mapa por un ledger H2 local explícito, con PK, límite de 500 referencias y bloqueo transaccional para concurrencia. No altera el MySQL de BusinessFlow.
- Validaciones: arranque cerrado por defecto; referencias falsas estrictas y rechazo de campos extra; proveedor distinto de fixture bloqueado; sin loopback o sin almacén explícito bloqueado; duplicados concurrentes idénticos; consulta tras reiniciar Java sin reenviar; límite controlado. El CI no llama a AppDTE ni SII. Prueba H2 de laboratorio, no capacidad productiva ni garantía de emisión exactamente una vez.

## Próximo contrato real (no habilitar aún)

La [documentación de EGGA](https://www.appdte.cl/docs/README.html) describe autenticación, envío de factura/boleta, firma XML y descarga; su [inicio rápido](https://www.appdte.cl/docs/QUICKSTART.html) describe resultados con folio, Track ID y estado. Estos nombres públicos no demuestran la exactitud del contrato instalado. No se ejecutó login ni envío.

Pendiente en PC laboratorio: GET de OpenAPI real de AppDTE 1.0 en localhost:8095; comparar rutas, esquemas, autenticación, estados y errores sin extraer credenciales. En particular, comprobar si permite identificar y consultar un documento tras timeout sin haber recibido el Track ID. Sin consulta inequívoca no implementar reenvío automático.

La [licencia publicada](https://www.appdte.cl/docs/LICENSE.html) permite instalar y usar sin costo, ofrece el código para estudio/auditoría/personalización y mantiene propiedad intelectual de EGGA; no asumir autorización para redistribuir o incluir comercialmente el código o binarios. Mantener integración independiente y confirmar términos escritos antes del empaquetado.

Diseño a validar en otro paso: BusinessFlow -> registro de intención DTE persistente -> adaptador de certificación aislado -> AppDTE -> SII (solo ambiente de certificación cuando se autorice y cumplan requisitos). Diferenciar recibido por AppDTE, enviado al SII, recibido/aceptado/rechazado por SII; ante un resultado indeterminado consultar antes de reenviar. Las boletas, facturas internas, anulaciones, Kafka, RabbitMQ y correos actuales no disparan una emisión tributaria. No configurar CAF/certificado ni llamar a SII en el laboratorio presente.
