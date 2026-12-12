# Arma las dos apps para descargar, en dist\:
#   Instalar-Audiolibros.cmd -> la app de Windows en un solo archivo (doble clic e Instalar)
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
# La APK no está en git: se agrega, para que la compu donde se instale la ofrezca al Noax.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path $raiz 'dist\Audiolibros-PC.zip'), 'Update')
[void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $raiz 'android\Audiolibros.apk'), 'Audiolibros/android/Audiolibros.apk')
$zip.Dispose()
& (Join-Path $raiz '.venv\Scripts\python.exe') (Join-Path $raiz 'paquete.py') (Join-Path $raiz 'dist\Audiolibros-PC.zip') (Join-Path $raiz 'dist\Instalar-Audiolibros.cmd')
if ($LASTEXITCODE) { throw 'paquete.py fallo' }
Get-ChildItem dist -Exclude Audiolibros-PC.zip | Select-Object Name, @{n='KB'; e={[math]::Round($_.Length / 1KB)}}

if ($Publicar) {
    $version = 'v' + (Get-Date -Format 'yyyy.MM.dd-HHmm')
    $notas = @"
**Para la PC (Windows 10/11):** con la app ya instalada en una compu de la casa, en la otra abrir PowerShell
y pegar ``irm http://IP-DE-ESA-COMPU:8765/instalar | iex``. Si no: bajar ``Instalar-Audiolibros.cmd``,
clic derecho > Propiedades > **Desbloquear** > Aceptar, y abrirlo con doble clic (Windows bloquea los
instaladores bajados sin firma digital paga).

**Para el Noax o cualquier Android:** bajar ``Audiolibros.apk`` en el dispositivo y abrirlo.
También se puede bajar desde la compu, con la app de Windows abierta: http://IP-DE-LA-COMPU:8765

Las dos se encuentran solas por el Wi-Fi de casa.
"@
    gh release create $version dist\Instalar-Audiolibros.cmd dist\Audiolibros.apk --title "Audiolibros $version" --notes $notas --latest
}
