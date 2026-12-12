# Deja que el Aura llegue a la compu por el Wi-Fi de casa. Necesita permiso de administrador.
#  - Marca la red Wi-Fi actual como "privada" (en "pública" Windows bloquea todo lo que entra).
#  - Abre el puerto 8765 (la app) y 8766 (para que el Aura encuentre la compu), solo en redes privadas.
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Start-Process powershell -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    exit
}
Get-NetConnectionProfile | Where-Object { $_.IPv4Connectivity -ne 'Disconnected' } | ForEach-Object {
    Set-NetConnectionProfile -InterfaceIndex $_.InterfaceIndex -NetworkCategory Private
    Write-Host "Red '$($_.Name)' marcada como privada."
}
Get-NetFirewallRule -DisplayName 'Audiolibros*' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName 'Audiolibros (app)' -Direction Inbound -Protocol TCP -LocalPort 8765 -Profile Private -Action Allow | Out-Null
New-NetFirewallRule -DisplayName 'Audiolibros (buscar compu)' -Direction Inbound -Protocol UDP -LocalPort 8766 -Profile Private -Action Allow | Out-Null
Write-Host 'Listo: el Aura ya puede conectarse a la compu.'
Start-Sleep -Seconds 4
