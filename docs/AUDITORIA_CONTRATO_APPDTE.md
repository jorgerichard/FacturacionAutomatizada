# AppDTE: inventario seguro del contrato local

## Ejecutar en el PC de laboratorio, no en producción

El proceso AppDTE Community previamente instalado exponía Swagger en el puerto 8095, con MySQL propio 3308. Estos datos son del laboratorio, no de un despliegue verificado hoy. El auditor no levanta ni modifica esos procesos, solo lee el documento OpenAPI.

Desde la raíz del checkout separado de BusinessFlow que tenga `feature/dte-adapter-lab` actualizado, con Java/AppDTE ya escuchando en loopback:

```powershell
py -3 scripts/audit_appdte_contract.py
```

Si el AppDTE instalado sirve su JSON en otra ruta, descarga manualmente **solo el OpenAPI local** desde su Swagger y ejecútalo sin red:

```powershell
py -3 scripts/audit_appdte_contract.py --file .\openapi.json
```

El script permite únicamente GET a `http://127.0.0.1:8095/api/docs/openapi.json`: sin proxy, redirección, token, login o POST. Limita el documento a 2 MiB. El modo archivo no realiza ninguna llamada. Devuelve inventario normalizado y huella SHA-256, métodos, rutas declaradas, tipos de campos/requeridos y códigos de respuesta. No imprime cuerpos, ejemplos, valores de contraseña/credenciales, ni URLs con parámetros. Las referencias externas y esquemas compuestos quedan sin resolver; revisar localmente. El CI prueba datos sintéticos, **no** demuestra compatibilidad de la instancia de Jorge.

## Evaluación antes de construir proveedor real

- Contrastar presencia y método de login, sendDTE, sendBOLETA, getDTE y trackingDTE (nombres de referencia; una ausencia no prueba que la capacidad no exista).
- Identificar campos reales para emisor, receptor, tipo documental, montos y respuesta; no inventar estructura a partir de facturas internas.
- Verificar autenticación/reautenticación y errores, diferenciando HTTP de recepción por AppDTE y aceptación tributaria. Las URLs de servidor del OpenAPI describen la API; **no** prueban el ambiente del SII al que AppDTE llama.
- Si hay un timeout tras envío, verificar con el contrato si existe identificador propio recuperable o folio/Track ID y una consulta inequívoca. Sin evidencia, no reintentar automáticamente: estado indeterminado y conciliación.
- No usar proveedor real, certificado, CAF, token, datos de clientes ni emisión. El laboratorio DTE permanece fuera de Gateway, Compose y facturación.

Fuentes públicas: [AppDTE Community](https://www.appdte.cl/docs/README.html), [inicio rápido](https://www.appdte.cl/docs/QUICKSTART.html), [licencia](https://www.appdte.cl/docs/LICENSE.html). El contrato OpenAPI público no pudo leerse en esta revisión; por eso se exige la versión instalada localmente.
