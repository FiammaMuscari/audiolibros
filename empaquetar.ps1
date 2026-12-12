# Arma las dos apps para descargar, en dist\:
#   Audiolibros-PC.zip  -> la app de Windows (descomprimir y doble clic en instalar.bat)
#   Audiolibros.apk     -> la app del Noax / Android
# Con -Publicar, además las sube como versión nueva a la página de descargas (GitHub, repo privado).
param([switch]$Publicar)
$ErrorActionPreference = 'Stop'
$raiz = $PSScriptRoot
Set-Location $raiz
New-Item -ItemType Directory -Force dist | Out-Null

& (Join-Path $raiz 'android\compilar.ps1')
Copy-Item android\Audiolibros.apk dist\Audiolibros.apk -Force

# Solo lo que está guardado en git: sin modelos, sin biblioteca, sin claves.
git archive --format=zip --prefix=Audiolibros/ -o dist\Audiolibros-PC.zip HEAD
if ($LASTEXITCODE) { throw 'git archive fallo' }
Get-ChildItem dist | Select-Object Name, @{n='KB'; e={[math]::Round($_.Length / 1KB)}}

if ($Publicar) {
    $version = 'v' + (Get-Date -Format 'yyyy.MM.dd-HHmm')
    $notas = @"
**Para la PC (Windows 10/11):** bajar ``Audiolibros-PC.zip``, descomprimir y hacer doble clic en ``instalar.bat``.
Instala Python si falta, la voz de Kokoro y el traductor (unos 2 GB en total) y abre la app.

**Para el Noax o cualquier Android:** bajar ``Audiolibros.apk`` en el dispositivo y abrirlo.
También se puede bajar desde la compu, con la app de Windows abierta: http://IP-DE-LA-COMPU:8765

Las dos se encuentran solas por el Wi-Fi de casa.
"@
    gh release create $version dist\Audiolibros-PC.zip dist\Audiolibros.apk --title "Audiolibros $version" --notes $notas --latest
}
