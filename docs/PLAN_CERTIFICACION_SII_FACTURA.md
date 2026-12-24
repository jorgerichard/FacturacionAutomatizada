# BusinessFlow: plan de certificación SII para factura electrónica

**Estado:** preparación, no habilitado para envío. AppDTE Community 1.0.0 está levantado en el PC de laboratorio y su Swagger responde. El `dte-service` de BusinessFlow solo simula con `officialDocument: false` y no tiene un proveedor real. Las facturas internas actuales no sirven como DTE ni como evidencia de certificación. El laboratorio ahora incorpora un registro H2 local exclusivamente sintético; la consulta tras reinicio no necesita una nueva emisión simulada. No es un registro tributario ni una base de datos operativa.

## Alcance

Empezar con factura electrónica; confirmar el tipo y los casos indicados en el **set oficial que el SII entregue al contribuyente**. El primer envío no se improvisa con una factura interna ni traslada sus folios. Boleta electrónica y anulaciones se gestionarán separadamente. Este documento no autoriza un envío ni postulaciones.

## Antes de cualquier envío (todo debe quedar verificado)

| Control | Evidencia mínima |
| --- | --- |
| Acceso al ambiente de prueba | El representante o usuario autorizado comprueba por su cuenta el acceso del contribuyente al ambiente de certificación y descarga el set que corresponde. Si ya es emisor, revisar el procedimiento aplicable sin iniciar otra postulación a ciegas. |
| Destino efectivo | Para facturas, identificar `maullin.sii.cl` como ambiente de certificación y comprobar **las URLs efectivas** de autenticación, envío y seguimiento que usa el proveedor. Una etiqueta de Swagger, el puerto local o un único valor de configuración no bastan. En laboratorio permitir solo destinos de certificación verificados y bloquear producción; no confiar en fallback automático ni redirecciones no verificadas. |
| Credenciales y material de prueba | El usuario autorizado configura localmente su certificado digital y los CAF/folios del ambiente de prueba, según el set y el tipo de documento. No copiar a GitHub, mensajes, capturas, trazas ni ejemplos una clave privada, certificado con contraseña, token o CAF. |
| Contrato local | Hacer GET de OpenAPI en loopback y validar versión, rutas y formato de respuesta sin iniciar sesión ni llamar a los endpoints de emisión. Configurar el puerto real 8095 aunque Swagger sugiera otro. |
| Adaptador | Implementar el proveedor de certificación en un entorno separado y apagado por defecto. Ante timeout ambiguo, consultar antes de reenviar; identificar la solicitud para que un reintento no duplique una emisión. Mantener fuera de la operación comercial, boletas internas automáticas y Resend. |
| Datos | Preparar exclusivamente los datos entregados por el SII para el set correspondiente. Revisar XML y consistencia de importes, referencias y tipo de documento localmente antes de solicitar aprobación. |

## Comprobación local sin emisión (PowerShell, en el PC de Jorge)
```powershell
$api = Invoke-RestMethod 'http://127.0.0.1:8095/api/docs/openapi.json' -TimeoutSec 5
$api.info | Select-Object title, version
$api.paths.PSObject.Properties.Name | Where-Object { $_ -match 'login|sendDTE|trackingDTE' }
```

Registrar solo título, versión y nombres de rutas. Para revisar la configuración de AppDTE, usar el archivo temporal **efectivamente usado por Java**, no asumir que la copia de trabajo es la activa. Informar solo los nombres de host necesarios, sin pegar el archivo. Si hay un destino desconocido o de producción, se bloquea la prueba.

## Cuando el usuario autorice una ejecución aparte

Aprobar el set, ambiente y alcance antes de iniciar. Guardar fecha, versión del adaptador, tipo de caso, folio de prueba, identificador de seguimiento y estado. Distinguir: **AppDTE recibió la solicitud**, **SII recibió el envío**, **SII aceptó/rechazó el documento**. Ninguno de esos estados por sí solo equivale a certificación completa. Si hay un resultado ambiguo, no repetir hasta revisar el seguimiento.

## Fuentes

- [SII: postulación para software propio o adquirido](https://maullin.sii.cl/dte/mn_postulacion.html)
- [SII: ambiente de certificación de factura electrónica](https://maullin.sii.cl/dte/menu.html)
- [SII: instrucciones del set de pruebas](https://www.sii.cl/servicios_online/docs/inst_set_pruebas.pdf)
- [AppDTE Community: documentación](https://www.appdte.cl/docs/)
