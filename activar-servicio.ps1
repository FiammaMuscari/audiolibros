# Hace que el servidor de audiolibros arranque solo al iniciar Windows (sin ventana) y lo levanta ahora.
$raiz = Split-Path -Parent $MyInvocation.MyCommand.Path
$pythonw = Join-Path $raiz '.venv\Scripts\pythonw.exe'
$script = Join-Path $raiz 'servicio.pyw'

$inicio = [Environment]::GetFolderPath('Startup')
$acceso = Join-Path $inicio 'Audiolibros.lnk'
$shell = New-Object -ComObject WScript.Shell
$lnk = $shell.CreateShortcut($acceso)
$lnk.TargetPath = $pythonw
$lnk.Arguments = '"' + $script + '"'
$lnk.WorkingDirectory = $raiz
$lnk.WindowStyle = 7
$lnk.Description = 'Servidor de audiolibros (Kokoro)'
$lnk.Save()
Write-Host "Arranque automatico: $acceso"

$ocupado = Get-NetTCPConnection -LocalPort 8765 -State Listen -ErrorAction SilentlyContinue
if ($ocupado) {
    Write-Host 'El servidor ya estaba andando.'
} else {
    Start-Process -FilePath $pythonw -ArgumentList ('"' + $script + '"') -WorkingDirectory $raiz -WindowStyle Hidden
    Start-Sleep -Seconds 4
}
try {
    $estado = Invoke-RestMethod http://127.0.0.1:8765/api/estado
    Write-Host "Servidor andando en http://localhost:8765 (convierte con: $($estado.dispositivo))"
} catch {
    Write-Host 'El servidor no respondio. Mira servidor.log'
}
