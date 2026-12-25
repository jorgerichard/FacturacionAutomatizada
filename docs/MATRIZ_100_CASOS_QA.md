# BusinessFlow: 100 casos de prueba y criterios de aceptación

Inventario de QA para el [borrador #3](https://github.com/jorgerichard/FacturacionAutomatizada/pull/3), con las ocho vistas visibles de la aplicación y las integraciones accesibles por API o en el laboratorio. El inventario no equivale a 100 ejecuciones. Solo usar cuentas, registros y buzones de prueba. Los PDF son internos, no DTE del SII.

**Estados al crear la matriz:** 24 casos con evidencia automatizada previa, 67 pendientes, 8 hallazgos de código por reproducir y 1 bloqueado por una dependencia externa. Un mismo recorrido puede aportar evidencia para varios criterios. No utilizar un CI verde como equivalencia de todos los casos.

- **A1:** afirmación cubierta por la [prueba integral con MySQL y buzón de laboratorio](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671035707). **A2:** cubierta por [PaymentReceiptHttpTest](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671884952/job/156357574493). **A3:** cubierta por `BusinessDocumentHttpTest` en [CI general](https://github.com/jorgerichard/FacturacionAutomatizada/actions/runs/50671884952).
- **P:** pendiente de ejecución o evidencia específica. **H:** el código sugiere una brecha, aún no confirmada mediante el caso indicado. **B:** bloqueado; se registra causa y condición de desbloqueo.
- **P0:** bloquea liberar el alcance afectado. **P1:** se decide con impacto y evidencia. **P2:** puede diferirse con registro. Sufijo **D:** requisito de despliegue o habilitación de ese servicio, no de un entorno local.

Referencias de navegación y alcance: `frontend/src/App.jsx` (menú, órdenes y movimientos), BFF/Gateway (rutas) y `frontend/e2e/payment-documents.mjs` (recorrido de laboratorio).

## IDENTIDAD, SESIÓN Y RESUMEN

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-001 | P0 | Entrar como administrador ficticio | Enviar credenciales válidas en Iniciar sesión. | Se abre Resumen y se muestran las funciones de administración permitidas. | A1 |
| QA-002 | P0 | Entrar como operador ficticio | Iniciar sesión con la cuenta de operador. | Se abre la aplicación sin acciones de correo reservadas al administrador. | A1 |
| QA-003 | P1 | Contraseña incorrecta | Enviar el usuario de prueba con contraseña errónea. | Se muestra un error; no se abre el panel ni queda iniciada la sesión. | P |
| QA-004 | P1 | Campos obligatorios de acceso | Dejar vacío correo y luego contraseña; intentar entrar. | No se inicia sesión y se indican los campos requeridos. | P |
| QA-005 | P0 | Acceso sin sesión | Abrir una ventana limpia y pedir un PDF interno por su URL de prueba. | La API responde 401 y no devuelve un PDF. | A1 |
| QA-006 | P0 | Sesión vencida | Usar una sesión de prueba expirada e intentar descargar un documento. | No se devuelve el documento y el usuario puede volver a iniciar sesión. | P |
| QA-007 | P1 | Recargar una sesión vigente | Iniciar sesión, navegar a una sección y recargar. | La sesión sigue activa; la vista inicial se carga sin pérdida de registros. | P |
| QA-008 | P0 | Cerrar sesión | Salir y volver con Atrás o recargar. | No reaparecen datos protegidos sin autenticación. | P |
| QA-009 | P1 | Navegación lateral | Abrir Resumen, Clientes, Productos, Inventario, Ventas, Facturas, Cobranzas y Boletas. | Cada sección muestra su vista sin pantallas en blanco ni errores de navegación. | P |
| QA-010 | P1 | Resumen con datos | Crear un cliente y una factura ficticios; volver a Resumen. | Las métricas que corresponden reflejan los registros y su ámbito de fechas. | P |
| QA-011 | P1 | Resumen vacío | Entrar con un conjunto de prueba sin registros. | Se muestran ceros o estados vacíos, no NaN ni errores. | P |
| QA-012 | P2 | Panel en pantalla pequeña | Abrir a 390 px y navegar hasta Facturas. | Se leen los datos y se puede llegar a las acciones esenciales. | P |

## CLIENTES

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-013 | P0 | Crear cliente | Registrar nombre, RUT único y correo ficticio. | Existe un solo cliente y aparece en la lista tras recargar. | P |
| QA-014 | P1 | Listar clientes | Cargar Clientes después de crear dos clientes de prueba. | Se muestran los dos registros con nombre, RUT y correo. | P |
| QA-015 | P1 | Buscar por nombre | Buscar parte del nombre de un cliente existente. | Se muestran las coincidencias; los demás registros no aparecen. | P |
| QA-016 | P1 | Buscar por RUT | Buscar un RUT que identifica un solo cliente. | Se muestra ese cliente, no uno con RUT distinto. | P |
| QA-017 | P2 | Búsqueda sin coincidencia | Buscar un texto que no existe y luego limpiarlo. | Aparece un estado vacío; al limpiar vuelven los resultados. | P |
| QA-018 | P1 | Campos obligatorios de cliente | Intentar guardar omitiendo nombre, RUT y correo por separado. | Cada variante inválida es rechazada y no crea registros. | P |
| QA-019 | P1 | Correo con formato inválido | Intentar registrar un cliente con correo sin arroba. | El formulario o servidor lo rechaza sin guardar. | P |
| QA-020 | P0 | RUT duplicado | Crear dos clientes con el mismo RUT en MySQL de prueba. | El segundo intento no crea otro cliente con ese RUT. | P |
| QA-021 | P0 | Editar cliente | Cambiar nombre y correo; recargar la lista. | Los valores nuevos aparecen y se conserva el mismo ID. | P |
| QA-022 | P2 | Cancelar edición de cliente | Editar un campo, pulsar Cancelar y recargar. | Se mantienen los valores anteriores. | P |
| QA-023 | P0 | Eliminar cliente sin referencias | En el servicio Cliente aislado, eliminar un cliente ficticio sin documentos; volver a listar. | Desaparece ese cliente. El borrador no expone la operación en el BFF ni en la pantalla. | P |
| QA-024 | P0 | Eliminar cliente con factura | En el laboratorio, intentar eliminar desde Cliente un registro que tiene una factura de prueba. | No se pierde ni queda huérfana la factura; si la operación no se ofrece desde la UI, reportar el resultado al nivel del servicio. | P |

## PRODUCTOS

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-025 | P1 | Abrir catálogo | Abrir Productos con registros ficticios en catálogo. | Se muestran nombre, SKU y precio sin errores de carga. | P |
| QA-026 | P1 | Buscar por texto | Buscar parte del nombre de un producto. | Solo se muestran las coincidencias esperadas. | P |
| QA-027 | P1 | Buscar por SKU | Introducir el SKU de un producto específico. | El resultado corresponde al SKU buscado. | P |
| QA-028 | P1 | Filtrar categoría | Elegir una categoría y volver a Todos. | El filtro no mezcla categorías y puede restablecerse. | P |
| QA-029 | P2 | Catálogo sin coincidencias | Combinar categoría y búsqueda que no dan resultados. | La lista queda vacía con un estado legible. | P |
| QA-030 | P0 | Editar nombre y precio | Editar producto ficticio con valores válidos; recargar. | Se conserva el SKU o ID esperado y persisten los cambios. | P |
| QA-031 | P1 | Rechazar precio negativo | Intentar guardar un precio inferior a cero. | No se publica el precio negativo ni se cambia el anterior. | P |
| QA-032 | P1 | SKU duplicado al editar | Cambiar el SKU de A por el de B en catálogo de prueba. | No aparecen dos productos con el mismo SKU. | P |
| QA-033 | P2 | Cancelar edición de producto | Cambiar el formulario sin guardar y salir. | La lista conserva los valores originales. | P |

## INVENTARIO

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-034 | P1 | Listar existencias | Abrir Inventario con existencias ficticias conocidas. | El SKU y el saldo coinciden con los datos cargados. | P |
| QA-035 | P1 | Buscar una existencia | Filtrar por SKU o nombre y limpiar el filtro. | Se muestran coincidencias y luego el listado completo. | P |
| QA-036 | P0 | Registrar entrada | Partir con 10 unidades y registrar una entrada de 3. | El saldo pasa a 13 para ese SKU. | P |
| QA-037 | P0 | Registrar salida | Partir con 10 unidades y registrar una salida de 3. | El saldo pasa a 7 para ese SKU. | P |
| QA-038 | P0 | Salida igual al saldo | Registrar salida de 10 sobre saldo de 10. | El saldo queda en cero para el producto correcto. | P |
| QA-039 | P0 | Salida que supera el saldo | Pedir salida de 11 sobre saldo de 10. | Se rechaza el movimiento y el saldo sigue en 10. | H |
| QA-040 | P1 | SKU inexistente | Intentar una entrada para un SKU no registrado. | Se informa que no existe; no se anuncia éxito ni se cambia otro SKU. | H |
| QA-041 | P1 | Cantidad inválida | Probar cero, un negativo y un valor no numérico. | No se registra un movimiento ni se modifica el saldo. | P |
| QA-042 | P0 | Persistencia del movimiento | Registrar una entrada; recargar y comparar saldo. | La entrada y el saldo sobreviven al cierre o recarga. | H |
| QA-043 | P0 | Aislamiento entre SKU | Mover stock de A con B visible al mismo tiempo. | Solo se modifica el saldo de A. | P |

## VENTAS Y COTIZACIONES

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-044 | P1 | Aislamiento de órdenes al cambiar de sesión | Crear una orden local con el usuario de prueba A; salir y entrar como B en la misma pestaña. | B no ve datos de órdenes de A que no estén autorizados para su sesión. | H |
| QA-045 | P1 | Crear orden borrador | Ingresar cliente, producto y cantidad ficticios y guardar. | Aparece una sola orden con los datos y el estado elegidos. | P |
| QA-046 | P0 | Persistir orden de venta | Crear una orden, recargar y abrir Ventas otra vez. | La misma orden sigue disponible tras recargar. | H |
| QA-047 | P0 | Calcular importe de orden | Elegir un producto cuyo precio de catálogo no sea 1.200 y multiplicar por tres. | El total usa el precio aplicable del producto por la cantidad. | H |
| QA-048 | P1 | Validar cantidad en venta | Intentar guardar una orden con cantidad cero y luego negativa. | La orden no queda registrada como válida. | P |
| QA-049 | P1 | Buscar orden | Crear dos órdenes distintas y filtrar por el dato visible en la búsqueda. | Solo aparece la coincidencia apropiada. | P |
| QA-050 | P1 | Filtrar por estado de venta | Seleccionar un estado específico y luego Todos. | Se muestran las órdenes correctas y se restablece el listado. | P |
| QA-051 | P1 | Cancelar nueva orden | Abrir el formulario, completar datos y cancelar. | No se agrega una orden al listado. | P |
| QA-052 | P1 | Acceso a cotizaciones | Consultar el listado API con sesión y buscar una vía visible a Cotizaciones desde el menú. | La API devuelve las cotizaciones autorizadas. La experiencia de navegación queda pendiente si no existe entrada visible. | H |
| QA-053 | P1 | Crear y recuperar cotización | Registrar una cotización con fixture válido y consultarla de nuevo. | La API devuelve la cotización guardada; la entrada a la vista debe verificarse aparte. | P |

## FACTURAS

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-054 | P0 | Crear factura pendiente | Seleccionar un cliente ficticio, indicar total positivo y emitir. | La factura recibe un identificador y queda pendiente. | A1 |
| QA-055 | P0 | Factura con cliente inexistente | Emitir indicando un ID de cliente ficticio inexistente. | Se rechaza; no se guarda una factura inválida. | P |
| QA-056 | P0 | Factura con total cero | Enviar una factura de total cero. | Se rechaza y no se agrega una fila al listado. | P |
| QA-057 | P0 | Factura con total negativo | Enviar total menor que cero. | Se rechaza y no se agrega una fila al listado. | P |
| QA-058 | P1 | Listar tras emitir | Emitir una factura y volver al listado. | Se muestra la misma factura con cliente, folio, total y estado. | A1 |
| QA-059 | P1 | Buscar por folio | Emitir dos facturas distintas y buscar un folio. | Aparece la factura correcta; el filtro no cambia datos. | P |
| QA-060 | P1 | Filtrar estado de factura | Con facturas de varios estados, elegir uno y luego Todos. | Se muestran las filas según el estado seleccionado. | P |
| QA-061 | P1 | Editar factura no pagada | Editar campos habilitados de una factura ficticia pendiente y recargar. | Los valores permitidos persisten sin crear otra factura. | P |
| QA-062 | P2 | Cancelar edición de factura | Cambiar datos en el formulario y cancelar. | La factura conserva sus datos originales. | P |
| QA-063 | P0 | Folios con concurrencia | Emitir dos o más facturas al mismo tiempo. | Los folios se mantienen únicos en las facturas aceptadas. | P |
| QA-064 | P0 | Ver factura inexistente | Pedir el detalle por un ID ficticio ausente. | Devuelve una respuesta de no encontrado, sin información de otra factura. | P |
| QA-065 | P0 | Validar importe de PDF factura | Descargar una factura de prueba con importe y moneda conocidos. | El PDF corresponde a la factura e indica total y estado correctos. | A1 |
| QA-066 | P1 | Doble clic en emitir | Simular doble clic rápido para la misma emisión de prueba. | El usuario recibe respuesta inequívoca; no aparece una segunda factura inadvertida. | P |

## COBRANZAS

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-067 | P1 | Abrir Cobranzas | Abrir la vista con una factura pagada y otra pendiente. | Aparece la pendiente; la pagada no sigue en la cartera por cobrar. | P |
| QA-068 | P1 | Buscar en Cobranzas | Buscar una factura por folio o cliente visible. | Aparece la coincidencia esperada. | P |
| QA-069 | P1 | Filtrar vencidas | Preparar una factura pendiente vencida y otra pendiente no vencida; elegir Vencida. | Aparece solo la factura que ya venció, sin modificar registros. | H |
| QA-070 | P0 | Confirmar un pago | Marcar pagada una factura válida pendiente. | Cambia a Pagada y solicita una boleta interna. | A1 |
| QA-071 | P0 | Pago con estado vacío | Enviar un estado vacío desde la API autorizada de prueba. | HTTP 400; sigue pendiente y sin solicitud de boleta. | A2 |
| QA-072 | P0 | Pago con estado desconocido | Enviar el estado Aprobada en una factura pendiente. | HTTP 400; sigue pendiente y sin solicitud de boleta. | A2 |
| QA-073 | P0 | Pago repetido o simultáneo | Enviar tres confirmaciones para una misma factura. | Hay un solo registro de emisión y una sola boleta automática. | A1 |
| QA-074 | P0 | Reversión de pago | Cambiar a Pendiente una factura de prueba ya pagada con boleta. | El resultado queda visible; no se presenta como una anulación automática de la boleta. | P |

## BOLETAS

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-075 | P0 | No emitir boleta anticipada | Crear factura pendiente y consultar boletas antes de pagar. | Ninguna boleta automática se relaciona con esa factura. | A1 |
| QA-076 | P0 | Emitir boleta después del pago | Pagar la factura y abrir Boletas desde la interfaz. | Aparece un único comprobante con la factura correcta. | A1 |
| QA-077 | P1 | Consultar boletas | Abrir lista con dos comprobantes conocidos. | Se muestran sin duplicados, con referencias e importes correctos. | P |
| QA-078 | P1 | Buscar boleta | Buscar un identificador o referencia visible y luego limpiarlo. | Solo aparece la coincidencia y luego vuelve el listado. | P |
| QA-079 | P1 | Crear boleta manual | Usar el formulario manual con una factura elegible de prueba y correo desactivado. | La creación autorizada es explícita; ningún correo sale por defecto. | P |
| QA-080 | P0 | Boleta con factura inexistente | Intentar crear una boleta manual para una factura que no existe. | Se rechaza sin crear comprobante ni alterar facturas. | P |
| QA-081 | P0 | Boleta con cliente inconsistente | Indicar un cliente distinto al vinculado a la factura. | Se rechaza o se corrige explícitamente según el contrato; no se emite a otro cliente. | P |
| QA-082 | P1 | Validar importe y moneda de boleta | Con un comprobante registrado, comparar datos del detalle y PDF. | El PDF refleja importe, moneda, fecha y referencia del comprobante. | A3 |
| QA-083 | P0 | Descargar boleta sin sesión | Consultar el PDF de una boleta ficticia desde un cliente anónimo. | Se rechaza y no se devuelve contenido del documento. | P |
| QA-084 | P1 | Persistencia de boleta | Consultar boleta tras recargar y reiniciar el servicio en pruebas. | Sigue disponible con el mismo identificador y sin duplicarse. | P |

## DOCUMENTOS Y CORREO

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-085 | P0 | PDF de factura autenticado | Descargar el documento de una factura válida. | Se recibe un PDF identificado como documento interno, no DTE. | A1 |
| QA-086 | P0 | PDF de boleta autenticado | Descargar el PDF desde la fila de una boleta. | Se recibe el comprobante interno de esa boleta. | A1 |
| QA-087 | P0 | Correo desactivado por defecto | Arrancar sin habilitar envíos y abrir factura y boleta. | El envío no está disponible y las descargas sí. | A1 |
| QA-088 | P0 | Permisos del operador | Con un usuario normal, intentar preparar o confirmar un correo de prueba. | El envío se rechaza; no se genera correo. | A1 |
| QA-089 | P0 | Previsualizar y cancelar | Abrir una previsualización y cerrar antes de confirmar. | El buzón no recibe mensajes y no se registra un intento de entrega. | A1 |
| QA-090 | P0 | Confirmar envíos al buzón aislado | Confirmar una factura y una boleta de prueba hacia Mailpit. | El buzón recibe exactamente dos correos con los PDF correspondientes. | A1 |
| QA-091 | P0 | Confirmación repetida | Enviar dos veces la misma confirmación de prueba. | No se agrega un segundo envío ni un intento duplicado. | A1 |
| QA-092 | P0 | Fallos del servidor SMTP | Interrumpir el SMTP local y confirmar un envío ficticio. | Se informa que no se confirmó; el historial no lo marca como entregado. | A1 |
| QA-093 | P0D | Confirmar entrega con Resend | Con nueva clave y autorización separada, enviar solo al buzón de pruebas aprobado. | Se confirma aceptación del proveedor y recepción del PDF en el buzón. | B |

## RESILIENCIA, DATOS Y CAPACIDAD

| ID | Prioridad | Caso | Cómo probar | Criterio de aceptación | Evidencia |
|---|---|---|---|---|---|
| QA-094 | P0 | Recuperar disponibilidad del Gateway | Detener el Gateway de laboratorio, comprobar el fallo de acceso y reiniciarlo. | Se recupera la respuesta de salud y vuelve a cargar el listado sin alteración de datos. | P |
| QA-095 | P0 | Reinicio del BFF con historial | Registrar un correo local de prueba, recrear el BFF sin habilitar correo y consultar historial. | Persiste el historial anterior sin exponer destinatario ni habilitar envíos. | A1 |
| QA-096 | P0 | Recuperarse de caída temporal de RabbitMQ | En laboratorio, confirmar un pago con el broker detenido y luego recuperarlo. | El pago permanece y se emite exactamente una boleta al recuperar mensajería. | P |
| QA-097 | P0 | Restaurar datos ante actualización fallida | Aplicar migración en copia autorizada y ensayar restauración por separado. | Se recuperan datos y el entorno restaurado arranca sin tocar el original. | P |
| QA-098 | P1 | Ráfagas 100 y 500 | Lanzar ráfagas separadas de listado de facturas y descarga de PDF. | Se registran respuestas exitosas, errores y p95 para ambas operaciones y tamaños. | A1 |
| QA-099 | P1 | Carga mixta sostenida | Combinar creación, lecturas y confirmaciones en Compose de laboratorio. | Se registran latencias y no se pierden ni duplican boletas de pagos confirmados. | A1 |
| QA-100 | P1D | Prueba de capacidad en infraestructura objetivo | Generar carga autorizada desde un equipo separado contra staging con datos sintéticos. | Se acuerdan límites de latencia y error; no se confunde CI con capacidad real. | P |

## Gestión de calidad y entrega

1. **Registro por ejecución.** Anotar fecha, commit, ambiente, caso y datos de prueba, resultado esperado/observado, estado y enlace a evidencia. Ante un fallo, registrar reproducibilidad, impacto y siguiente acción. No adjuntar secretos ni datos personales.
2. **Integración a main.** Exigir CI general e integral del último commit y revisión de los P0 del alcance que se integra. Las funciones de interfaz que no persisten deben quedar identificadas como no listas para producción. No fusionar sin autorización.
3. **Despliegue.** Exigir un respaldo y restauración probados en copia autorizada; validar datos y colas históricas. Mantener por defecto correo manual y legado desactivados. Activar correo externo solo después de validar la entrega y contar con autorización aparte.
4. **Capacidad y operación.** Medir errores y p95 bajo concurrencia acordada; publicar el ambiente de prueba y distinguir una ráfaga en CI de capacidad sostenida en la infraestructura objetivo. Revisar integridad y duplicados, no solo HTTP 200.
5. **Orden recomendado.** Ejecutar primero un recorrido transversal de navegador; luego reproducir persistencia de Ventas e Inventario, el filtro Vencida de Cobranzas y la recuperación de RabbitMQ. Registrar claramente los bloqueos que no se puedan ejecutar sin recursos adicionales.
