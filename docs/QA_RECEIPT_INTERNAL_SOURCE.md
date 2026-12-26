# Consulta interna autenticada de pago: Receipt → Billing

La información canónica para recuperar una boleta deja de publicarse en `/api/invoices/{id}/receipt-source`. Receipt usa `GET /internal/invoices/{id}/receipt-source` directamente en Billing, fuera del Gateway. Solo la ruta estrecha de lectura acepta la credencial dedicada X-BusinessFlow-Receipt-Token; una clave ausente/incorrecta se rechaza antes de consultar los datos, y no se sigue una redirección HTTP. Un pago inexistente/no verificable conserva sus reglas anteriores. Nunca se usa como JWT ni se devuelve al navegador.

## Configuración antes de actualizar un entorno
- Generar un valor aleatorio exclusivo de 32 bytes; por ejemplo, en PowerShell con Node instalado: `node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"`. Copiarlo a RECEIPT_BILLING_INTERNAL_TOKEN en el archivo local .env (no pegar en chat ni versionarlo). No reutilizar JWT_SECRET, contraseñas de BD ni SMTP.
- Compose lo entrega solamente a Billing y Receipt. Reiniciar ambas versiones conjuntamente tras respaldar y probar la migración. Sin valor válido, la recuperación manual responde 503; desde la verificación de eventos RabbitMQ, la generación automática también queda pendiente con reintento (no se descarta el mensaje ni se emite una boleta sin verificar).
- Rotar de forma coordinada. Nunca incluir la credencial en logs, interfaz, URLs o archivos versionados. Transportar por red interna; antes de producción, configurar TLS/mTLS y un gestor de secretos.

## Pruebas y límites
Pruebas de Billing, cliente HTTP y CI con credenciales ficticias: ruta pública 404, ausencia 401, error 403, clave válida 200 para pago confirmado, 409 para impaga, y recuperación de boleta por interfaz sin duplicados. No habilita servicios externos ni SII. El resto de endpoints internos y RabbitMQ aún requieren su propia frontera de identidad/autorización; no equivale a aislamiento multiempresa ni permite exponer puertos de microservicios.
