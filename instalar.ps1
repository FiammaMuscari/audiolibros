# Instalador de Audiolibros para PC. Sirve para cualquier compu con Windows 10 u 11.
#  1. Busca Python 3.10-3.13 (si no hay, instala Python 3.12 solo para este usuario).
#  2. Instala las librerías; con placa NVIDIA usa la placa, si no el procesador.
#  3. Baja Kokoro (voz, ~340 MB) y el traductor NLLB (~1,4 GB).
#  4. Crea los accesos directos (menú Inicio, escritorio, arranque con Windows).
#  5. Pide permiso de administrador para abrir el Wi-Fi de casa al Aura.
$ErrorActionPreference = 'Stop'
$raiz = $PSScriptRoot
Set-Location $raiz
function Paso($t) { Write-Host "`n== $t" -ForegroundColor Cyan }

Paso 'Python'
$python = $null
foreach ($v in '3.13', '3.12', '3.11', '3.10') {
    try { $p = & py "-$v" -c 'import sys; print(sys.executable)' 2>$null; if ($LASTEXITCODE -eq 0 -and $p) { $python = $p.Trim(); break } } catch {}
}
if (-not $python) {
    Write-Host 'No hay Python: se instala Python 3.12 (gratis, solo para este usuario).'
    winget install --id Python.Python.3.12 -e --scope user --accept-source-agreements --accept-package-agreements
    $python = Join-Path $env:LOCALAPPDATA 'Programs\Python\Python312\python.exe'
}
Write-Host "Usando $python"
if (-not (Test-Path '.venv\Scripts\python.exe')) { & $python -m venv .venv }
$py = Join-Path $raiz '.venv\Scripts\python.exe'
& $py -m pip install --upgrade pip --quiet

Paso 'Librerías'
& $py -m pip install -r requirements.txt --quiet
$cuda = $null
try {
    $smi = & nvidia-smi 2>$null | Out-String
    if ($smi -match 'CUDA Version:\s*([0-9]+)\.([0-9]+)') { $cuda = [version]"$($Matches[1]).$($Matches[2])" }
} catch {}
if ($cuda -and $cuda -ge [version]'12.4') {
    Write-Host "Placa NVIDIA (CUDA $cuda): se usa la placa de video."
    & $py -m pip uninstall -y onnxruntime --quiet 2>$null
    & $py -m pip install -r requirements-nvidia.txt --quiet
} else {
    if ($cuda) { Write-Host "Placa NVIDIA con driver viejo (CUDA $cuda). Actualiza el driver para usarla; por ahora, procesador." }
    else { Write-Host 'Sin placa NVIDIA: se usa el procesador.' }
    & $py -m pip install -r requirements-procesador.txt --quiet
}

Paso 'Voz de Kokoro y traductor'
New-Item -ItemType Directory -Force models, models\nllb | Out-Null
$kokoro = 'https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.0'
$nllb = 'https://huggingface.co/JustFrederik/nllb-200-distilled-1.3B-ct2-int8/resolve/main'
$archivos = @(
    @("$kokoro/kokoro-v1.0.onnx", 'models\kokoro-v1.0.onnx'),
    @("$kokoro/voices-v1.0.bin", 'models\voices-v1.0.bin'),
    @("$nllb/config.json", 'models\nllb\config.json'),
    @("$nllb/shared_vocabulary.txt", 'models\nllb\shared_vocabulary.txt'),
    @("$nllb/sentencepiece.bpe.model", 'models\nllb\sentencepiece.bpe.model'),
    @("$nllb/model.bin", 'models\nllb\model.bin')
)
foreach ($a in $archivos) {
    if (Test-Path $a[1]) { continue }
    Write-Host "Bajando $($a[1])…"
    curl.exe -L --fail --retry 3 -o "$($a[1]).parcial" $a[0]
    if ($LASTEXITCODE) { throw "No se pudo bajar $($a[0])" }
    Move-Item "$($a[1]).parcial" $a[1]
}

Paso 'Accesos directos'
$pythonw = Join-Path $raiz '.venv\Scripts\pythonw.exe'
$app = Join-Path $raiz 'Audiolibros.pyw'
$shell = New-Object -ComObject WScript.Shell
function Acceso($ruta, $extra) {
    $l = $shell.CreateShortcut($ruta)
    $l.TargetPath = $pythonw
    $l.Arguments = "`"$app`" $extra"
    $l.WorkingDirectory = $raiz
    $l.IconLocation = Join-Path $raiz 'icono.ico'
    $l.Description = 'Genera audiolibros con Kokoro para el Aura'
    $l.Save()
}
Acceso (Join-Path ([Environment]::GetFolderPath('Programs')) 'Audiolibros.lnk') ''
Acceso (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Audiolibros.lnk') ''
Acceso (Join-Path ([Environment]::GetFolderPath('Startup')) 'Audiolibros.lnk') '--oculto'

Paso 'Wi-Fi de casa'
Write-Host 'Windows va a pedir permiso de administrador para dejar entrar al Aura (solo en redes privadas).'
Start-Process powershell -Verb RunAs -Wait -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$raiz\permitir-red.ps1`""

Paso 'Listo'
Start-Process $pythonw -ArgumentList "`"$app`"" -WorkingDirectory $raiz
Write-Host 'Audiolibros quedó instalado y abierto. En el Aura, abre la app Audiolibros.'
