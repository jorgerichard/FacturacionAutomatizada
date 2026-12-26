$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$frontendDir = Join-Path $root "frontend"
$composeFiles = @("-f", (Join-Path $root "docker-compose.yml"))
$localCompose = Join-Path $root "docker-compose.local.yml"
if (Test-Path $localCompose) {
    $composeFiles += @("-f", $localCompose)
}

Write-Host "Levantando stack de microservicios con Docker..." -ForegroundColor Cyan
& docker compose @composeFiles up -d --build
if ($LASTEXITCODE -ne 0) {
    throw "Docker Compose finalizó con código $LASTEXITCODE."
}

Write-Host "Iniciando frontend en $frontendDir..." -ForegroundColor Cyan
Start-Process -FilePath "powershell" -ArgumentList "-NoExit", "-Command", "Set-Location '$frontendDir'; npm install; npm run dev -- --host 0.0.0.0" -WorkingDirectory $root | Out-Null

Write-Host "" 
Write-Host "La aplicación quedó disponible en:" -ForegroundColor Green
Write-Host "- Gateway: http://localhost:8080"
Write-Host "- Frontend: http://localhost:3000"
Write-Host "- Eureka: http://localhost:8761"
Write-Host "- Spring Boot Admin: http://localhost:9090"
