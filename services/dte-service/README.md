# BusinessFlow: laboratorio DTE simulado

Adaptador limpio e independiente para acordar el contrato antes de una integración real.
Se ejecuta únicamente con referencias de prueba y escucha en loopback; no forma parte del
Compose base, del Gateway ni del flujo de facturación actual.

## Ejecutar el laboratorio

Requiere Java 17 y Maven. Desde la raíz del repositorio:

```shell
mvn -f services/dte-service/pom.xml verify
BUSINESSFLOW_DTE_PROVIDER=fixture java -jar services/dte-service/target/dte-service-0.0.1-SNAPSHOT.jar
```

En PowerShell, establece `$env:BUSINESSFLOW_DTE_PROVIDER = 'fixture'` antes del comando
`java -jar`. Sin la activación explícita, o con un proveedor distinto de `fixture`, el
arranque se rechaza. No abrir el puerto de escucha a otras máquinas.

- `GET http://127.0.0.1:8098/api/health` verifica que el laboratorio arrancó.
- `POST http://127.0.0.1:8098/internal/dte/mock/submissions` acepta el JSON de ejemplo:
  `{"invoiceReference":"BF-FIXTURE-INVOICE01","fixtureOnly":true}`.
- `GET http://127.0.0.1:8098/internal/dte/mock/submissions/BF-FIXTURE-INVOICE01` consulta una simulación registrada.

La referencia debe comenzar exactamente con `BF-FIXTURE-`, seguida de 1 a 32 letras
mayúsculas ASCII o números. Se rechazan los campos adicionales, las referencias no
sintéticas y la omisión de la autorización literal `fixtureOnly: true`.

La respuesta identifica la simulación como `SIMULADO` y `officialDocument: false`.
Repetir la referencia devuelve el mismo resultado sin crear otro registro. El registro
de consultas vive en memoria, limitado a 500 referencias por ejecución; al reiniciar
debe enviarse la simulación de nuevo, y su identificador sigue siendo el mismo.

## Alcance

No genera documentos válidos, XML tributario, folios ni firmas. No usa certificados,
CAF, credenciales, datos reales ni correo. No incluye código, artefactos ni llamadas
a AppDTE ni al SII. La aceptación aquí comprueba solo el contrato simulado y no tiene
valor de certificación. Cualquier futura integración real requiere otra decisión,
documentación y licencia verificadas, y un plan de pruebas separado.
