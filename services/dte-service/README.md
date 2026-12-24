# BusinessFlow: laboratorio DTE simulado

Adaptador limpio e independiente para acordar el contrato antes de una integración real.
Se ejecuta únicamente con referencias de prueba y escucha en loopback; no forma parte del
Compose base, del Gateway ni del flujo de facturación actual.

## Ejecutar el laboratorio

Requiere Java 17 y Maven. Desde la raíz del repositorio:

```shell
mvn -f services/dte-service/pom.xml verify
BUSINESSFLOW_DTE_PROVIDER=fixture BUSINESSFLOW_DTE_STORE=/tmp/businessflow-dte-fixture java -jar services/dte-service/target/dte-service-0.0.1-SNAPSHOT.jar
```

En PowerShell:
```powershell
$env:BUSINESSFLOW_DTE_PROVIDER = 'fixture'
$env:BUSINESSFLOW_DTE_STORE = Join-Path $env:TEMP 'businessflow-dte-fixture'
java -jar services/dte-service/target/dte-service-0.0.1-SNAPSHOT.jar
```
Sin activación explícita, un proveedor distinto de `fixture`, una dirección que no sea loopback o una ruta de almacén ausente, el arranque se rechaza. Usa una ruta absoluta local con el directorio padre existente, no una URL JDBC. No abrir el puerto a otras máquinas.

- `GET http://127.0.0.1:8098/api/health` verifica que el laboratorio arrancó.
- `POST http://127.0.0.1:8098/internal/dte/mock/submissions` acepta el JSON de ejemplo:
  `{"invoiceReference":"BF-FIXTURE-INVOICE01","fixtureOnly":true}`.
- `GET http://127.0.0.1:8098/internal/dte/mock/submissions/BF-FIXTURE-INVOICE01` consulta una simulación registrada.

La referencia debe comenzar exactamente con `BF-FIXTURE-`, seguida de 1 a 32 letras
mayúsculas ASCII o números. Se rechazan los campos adicionales, las referencias no
sintéticas y la omisión de la autorización literal `fixtureOnly: true`.

La respuesta identifica la simulación como `SIMULADO` y `officialDocument: false`.
Repetir la referencia devuelve el mismo resultado sin crear otro registro. El ledger H2 local (`.mv.db`), exclusivamente de referencias sintéticas, conserva hasta 500 referencias por almacén. Al reiniciar Java con la misma ruta, consulta GET antes de volver a enviar un POST: debe devolver la simulación persistida. Si la capacidad se agota, una referencia nueva recibe 503; las consultas y repeticiones de referencias ya registradas siguen funcionando. Usar `memory` solamente para pruebas unitarias desechables; no representa recuperación persistente. No subir el archivo H2 al repositorio. Si desaparece el ledger durante la ejecución, health, consultas y nuevos registros fallan con 503 en vez de recrearlo silenciosamente.

## Alcance

No genera documentos válidos, XML tributario, folios ni firmas. No usa certificados,
CAF, credenciales, datos reales ni correo. No incluye código, artefactos ni llamadas
a AppDTE ni al SII. La aceptación aquí comprueba solo el contrato simulado y no tiene
valor de certificación. Cualquier futura integración real requiere otra decisión,
documentación y licencia verificadas, y un plan de pruebas separado.
