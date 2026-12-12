# Desinstala Audiolibros (lo llama Configuración > Aplicaciones). Deja los audios que ya están en el Noax.
# -Silencioso: sin preguntar ni avisar (para actualizar desde un script).
param([switch]$Silencioso)
Add-Type -AssemblyName System.Windows.Forms
$destino = Join-Path $env:LOCALAPPDATA 'Programs\Audiolibros'
$r = if ($Silencioso) { 'Yes' } else { [System.Windows.Forms.MessageBox]::Show(
    "¿Desinstalar Audiolibros?`n`nSe borran la app, la voz, el traductor y los audios generados en esta compu. Lo que ya está en el Noax se queda.",
    'Audiolibros', 'YesNo', 'Question') }
if ($r -ne 'Yes') { exit }

# Cerrar la app si está abierta
Get-CimInstance Win32_Process -Filter "Name = 'pythonw.exe'" | Where-Object { $_.CommandLine -like "*$destino*" } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Start-Sleep -Seconds 1

foreach ($carpeta in 'Programs', 'Desktop', 'Startup') {
    Remove-Item (Join-Path ([Environment]::GetFolderPath($carpeta)) 'Audiolibros.lnk') -ErrorAction SilentlyContinue
}
Remove-Item 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Audiolibros' -Recurse -ErrorAction SilentlyContinue

# Las reglas del firewall necesitan permiso de administrador
if (Get-NetFirewallRule -DisplayName 'Audiolibros*' -ErrorAction SilentlyContinue) {
    Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList '-NoProfile -Command "Get-NetFirewallRule -DisplayName ''Audiolibros*'' | Remove-NetFirewallRule"' -ErrorAction SilentlyContinue
}

Set-Location $env:TEMP
Remove-Item $destino -Recurse -Force -ErrorAction SilentlyContinue
if (-not $Silencioso) { [System.Windows.Forms.MessageBox]::Show('Audiolibros se desinstaló.', 'Audiolibros', 'OK', 'Information') | Out-Null }
