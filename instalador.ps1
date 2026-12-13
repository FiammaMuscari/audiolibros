# Instalador de Audiolibros para PC, con ventana y botones (Windows 10/11).
# Lo abre "Instalar Audiolibros.cmd". Con -Automatico instala solo (para pruebas); -SinRed omite el paso de red.
param([switch]$Automatico, [switch]$SinRed)
# Para pruebas del instalador de un solo archivo (que no pasa parámetros).
if ($env:AUDIOLIBROS_AUTOMATICO -eq '1') { $Automatico = $true }
if ($env:AUDIOLIBROS_SIN_RED -eq '1') { $SinRed = $true }

Add-Type -AssemblyName System.Windows.Forms, System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$origen = $PSScriptRoot
$destino = Join-Path $env:LOCALAPPDATA 'Programs\Audiolibros'
$fuente = New-Object System.Drawing.Font('Segoe UI', 10)
$fuenteTitulo = New-Object System.Drawing.Font('Segoe UI Semibold', 18)
$fuenteNegrita = New-Object System.Drawing.Font('Segoe UI Semibold', 10)

# ---------- ventana ----------
$f = New-Object System.Windows.Forms.Form
$f.Text = 'Instalar Audiolibros'
$f.ClientSize = New-Object System.Drawing.Size(560, 470)
$f.FormBorderStyle = 'FixedDialog'
$f.MaximizeBox = $false
$f.StartPosition = 'CenterScreen'
$f.BackColor = [System.Drawing.Color]::White
$f.Font = $fuente
if (Test-Path "$origen\icono.ico") { $f.Icon = New-Object System.Drawing.Icon((New-Object System.IO.MemoryStream(,[System.IO.File]::ReadAllBytes("$origen\icono.ico")))) }

function Etiqueta($texto, $x, $y, $w, $h, $fnt) {
    $l = New-Object System.Windows.Forms.Label
    $l.Text = $texto; $l.Location = New-Object System.Drawing.Point($x, $y); $l.Size = New-Object System.Drawing.Size($w, $h)
    if ($fnt) { $l.Font = $fnt }
    $f.Controls.Add($l); return $l
}
function Casilla($texto, $y, $marcada) {
    $c = New-Object System.Windows.Forms.CheckBox
    $c.Text = $texto; $c.Checked = $marcada; $c.Location = New-Object System.Drawing.Point(28, $y); $c.Size = New-Object System.Drawing.Size(500, 26)
    $f.Controls.Add($c); return $c
}
function Boton($texto, $x, $w) {
    $b = New-Object System.Windows.Forms.Button
    $b.Text = $texto; $b.Location = New-Object System.Drawing.Point($x, 415); $b.Size = New-Object System.Drawing.Size($w, 36)
    $f.Controls.Add($b); return $b
}

if (Test-Path "$origen\android\res\drawable\icono.png") {
    $logo = New-Object System.Windows.Forms.PictureBox
    $logo.Image = [System.Drawing.Image]::FromStream((New-Object System.IO.MemoryStream(,[System.IO.File]::ReadAllBytes("$origen\android\res\drawable\icono.png"))))
    $logo.SizeMode = 'Zoom'; $logo.Location = New-Object System.Drawing.Point(24, 20); $logo.Size = New-Object System.Drawing.Size(64, 64)
    $f.Controls.Add($logo)
}
Etiqueta 'Audiolibros' 100 22 420 36 $fuenteTitulo | Out-Null
Etiqueta 'Convierte tus libros EPUB y PDF en audiolibros con la voz de Kokoro, para escucharlos en tu Noax o cualquier Android.' 100 58 440 44 $null | Out-Null

$libreGB = [math]::Round((Get-PSDrive ($env:LOCALAPPDATA.Substring(0, 1))).Free / 1GB, 1)
$tieneNvidia = $false
try { $tieneNvidia = [bool](Get-CimInstance Win32_VideoController | Where-Object Name -match 'NVIDIA') } catch {}
$info = Etiqueta '' 28 112 510 66 $null
$info.Text = "Se instala en: $destino`r`nEspacio libre: $libreGB GB · necesita $(if ($tieneNvidia) { 'unos 5 GB' } else { 'unos 2,5 GB' })`r`n" +
    $(if ($tieneNvidia) { 'Placa NVIDIA encontrada: los audios se generan rápido.' } else { 'Sin placa NVIDIA: se usa el procesador (más lento, igual funciona).' })

$cEscritorio = Casilla 'Crear acceso directo en el escritorio' 188 $true
$cInicio = Casilla 'Abrir con Windows (sin ventana, para que el Noax siempre la encuentre)' 216 $true
$cTraductor = Casilla 'Traductor inglés → español (descarga 1,4 GB más)' 244 $true

$paso = Etiqueta '' 28 290 510 24 $fuenteNegrita
$barra = New-Object System.Windows.Forms.ProgressBar
$barra.Location = New-Object System.Drawing.Point(28, 318); $barra.Size = New-Object System.Drawing.Size(504, 22); $barra.Visible = $false
$f.Controls.Add($barra)
$detalle = Etiqueta '' 28 346 510 60 $null
$detalle.ForeColor = [System.Drawing.Color]::DimGray

$bInstalar = Boton 'Instalar' 330 100
$bCancelar = Boton 'Cancelar' 438 94
$f.AcceptButton = $bInstalar
$bCancelar.Add_Click({ $f.Close() })

# ---------- el trabajo (en segundo plano, para que la ventana no se congele) ----------
$estado = [hashtable]::Synchronized(@{ paso = ''; pct = 0; detalle = ''; fin = $false; error = $null; ip = '' })

$trabajo = {
    param($estado, $origen, $destino, $op)
    $ErrorActionPreference = 'Stop'
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $registro = Join-Path $env:TEMP 'Audiolibros-instalacion.log'
    function Anotar($t) { Add-Content -Path $registro -Value ("[{0:HH:mm:ss}] {1}" -f (Get-Date), $t) -Encoding UTF8 }
    Set-Content -Path $registro -Value "Instalación de Audiolibros en $destino" -Encoding UTF8
    $estado.registro = $registro
    # Si la app (o algo de su Python) está abierta, Windows no deja reemplazar sus archivos
    # ("Acceso denegado ... onnxruntime_providers_shared.dll"): se cierra y se espera a que suelte todo.
    function CerrarApp {
        for ($i = 0; $i -lt 20; $i++) {
            $abiertos = @(Get-CimInstance Win32_Process | Where-Object {
                ($_.ExecutablePath -and $_.ExecutablePath -like "$destino\*") -or ($_.CommandLine -and $_.CommandLine -like "*$destino\Audiolibros.pyw*") })
            if (-not $abiertos) { return }
            foreach ($a in $abiertos) { Anotar "Cerrando $($a.Name) ($($a.ProcessId))"; Stop-Process -Id $a.ProcessId -Force -ErrorAction SilentlyContinue }
            Start-Sleep -Milliseconds 700
        }
        throw 'La app Audiolibros sigue abierta y no se pudo cerrar. Ciérrala ("Cerrar del todo") y vuelve a intentar.'
    }
    function Paso($t, $p) { $estado.paso = $t; $estado.pct = $p; $estado.detalle = ''; Anotar "== $t" }
    function Correr($exe, $argumentos) {
        $pi = New-Object System.Diagnostics.ProcessStartInfo($exe, $argumentos)
        $pi.UseShellExecute = $false; $pi.CreateNoWindow = $true
        $pi.RedirectStandardOutput = $true; $pi.RedirectStandardError = $true
        Anotar "> $exe $argumentos"
        $p = [System.Diagnostics.Process]::Start($pi)
        $err = $p.StandardError.ReadToEndAsync()
        while (-not $p.StandardOutput.EndOfStream) {
            $linea = $p.StandardOutput.ReadLine()
            if ($linea.Trim()) { $estado.detalle = $linea.Trim(); Anotar $linea }
        }
        $p.WaitForExit()
        if ($err.Result) { Anotar $err.Result }
        Anotar "  (código $($p.ExitCode))"
        if ($p.ExitCode -ne 0) { throw "Falló: $exe $argumentos`n$($err.Result)" }
    }
    function Bajar($url, $archivo, $desde, $hasta) {
        if (Test-Path $archivo) { return }
        $parcial = "$archivo.parcial"
        $r = [System.Net.HttpWebRequest]::Create($url)
        $r.UserAgent = 'Audiolibros-instalador'
        $resp = $r.GetResponse()
        $total = $resp.ContentLength
        $entrada = $resp.GetResponseStream()
        $salida = [System.IO.File]::Create($parcial)
        $buf = New-Object byte[] (1MB)
        $hecho = 0
        try {
            while (($n = $entrada.Read($buf, 0, $buf.Length)) -gt 0) {
                $salida.Write($buf, 0, $n); $hecho += $n
                if ($total -gt 0) {
                    $estado.pct = [int]($desde + ($hasta - $desde) * $hecho / $total)
                    $estado.detalle = '{0:N0} de {1:N0} MB' -f ($hecho / 1MB), ($total / 1MB)
                }
            }
        } finally { $salida.Close(); $entrada.Close(); $resp.Close() }
        Move-Item $parcial $archivo -Force
    }
    try {
        Paso 'Copiando la app' 2
        CerrarApp
        New-Item -ItemType Directory -Force $destino | Out-Null
        if ((Resolve-Path $origen).Path -ne (Resolve-Path $destino).Path) {
        Get-ChildItem $origen -Force | Where-Object { $_.Name -notin '.venv', 'models', 'biblioteca', 'dist', '.git', '__pycache__', 'servidor.log' } |
            ForEach-Object { Copy-Item $_.FullName (Join-Path $destino $_.Name) -Recurse -Force }
        }

        Paso 'Buscando Python' 6
        $python = $null
        foreach ($v in '3.13', '3.12', '3.11', '3.10') {
            try {
                $s = & py "-$v" -c 'import sys; print(sys.executable)' 2>$null
                if ($LASTEXITCODE -eq 0 -and $s) { $python = "$s".Trim(); break }
            } catch {}
        }
        if (-not $python) {
            Paso 'Instalando Python 3.12 (gratis, solo para este usuario)' 8
            Correr 'winget' 'install --id Python.Python.3.12 -e --scope user --silent --accept-source-agreements --accept-package-agreements'
            $python = Join-Path $env:LOCALAPPDATA 'Programs\Python\Python312\python.exe'
        }

        Paso 'Preparando Python para la app' 14
        $py = Join-Path $destino '.venv\Scripts\python.exe'
        if (-not (Test-Path $py)) { Correr $python "-m venv `"$destino\.venv`"" }
        Correr $py '-m pip install --upgrade pip --disable-pip-version-check'

        Paso 'Instalando librerías' 20
        CerrarApp
        Correr $py "-m pip install -r `"$destino\requirements.txt`" --disable-pip-version-check"
        $cuda = $null
        try {
            $smi = & nvidia-smi 2>$null | Out-String
            if ($smi -match 'CUDA Version:\s*([0-9]+)\.([0-9]+)') { $cuda = [version]"$($Matches[1]).$($Matches[2])" }
        } catch {}
        # onnxruntime y onnxruntime-gpu comparten carpeta: si se saca uno con el otro instalado, el que
        # queda se rompe ("no attribute InferenceSession"). Se sacan los dos y se instala uno limpio.
        try { Correr $py '-m pip uninstall -y onnxruntime onnxruntime-gpu' } catch {}
        if ($cuda -and $cuda -ge [version]'12.4') {
            Paso "Instalando el motor para la placa NVIDIA (CUDA $cuda)" 38
            $motor = 'requirements-nvidia.txt'
        } else {
            Paso 'Instalando el motor para el procesador' 38
            $motor = 'requirements-procesador.txt'
        }
        Correr $py "-m pip install --force-reinstall --no-deps -r `"$destino\$motor`" --disable-pip-version-check"
        Correr $py "-m pip install -r `"$destino\$motor`" --disable-pip-version-check"
        Correr $py '-c "import onnxruntime as o; o.InferenceSession"'

        $modelos = Join-Path $destino 'models'
        New-Item -ItemType Directory -Force "$modelos\nllb" | Out-Null
        # Si los modelos ya están junto al instalador (otra instalación), se copian en vez de bajarlos.
        foreach ($m in 'kokoro-v1.0.onnx', 'voices-v1.0.bin', 'nllb\config.json', 'nllb\shared_vocabulary.txt', 'nllb\sentencepiece.bpe.model', 'nllb\model.bin') {
            if ((Test-Path "$origen\models\$m") -and -not (Test-Path "$modelos\$m")) { Copy-Item "$origen\models\$m" "$modelos\$m" }
        }
        $kokoro = 'https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.0'
        Paso 'Bajando la voz de Kokoro' 55
        Bajar "$kokoro/kokoro-v1.0.onnx" "$modelos\kokoro-v1.0.onnx" 55 63
        Bajar "$kokoro/voices-v1.0.bin" "$modelos\voices-v1.0.bin" 63 65
        if ($op.traductor) {
            Paso 'Bajando el traductor inglés → español' 65
            $nllb = 'https://huggingface.co/JustFrederik/nllb-200-distilled-1.3B-ct2-int8/resolve/main'
            foreach ($a in 'config.json', 'shared_vocabulary.txt', 'sentencepiece.bpe.model') { Bajar "$nllb/$a" "$modelos\nllb\$a" 65 66 }
            Bajar "$nllb/model.bin" "$modelos\nllb\model.bin" 66 90
        }

        Paso 'Creando accesos directos' 91
        $pythonw = Join-Path $destino '.venv\Scripts\pythonw.exe'
        $app = Join-Path $destino 'Audiolibros.pyw'
        $shell = New-Object -ComObject WScript.Shell
        function Acceso($ruta, $extra) {
            $l = $shell.CreateShortcut($ruta)
            $l.TargetPath = $pythonw; $l.Arguments = "`"$app`" $extra"; $l.WorkingDirectory = $destino
            $l.IconLocation = "$destino\icono.ico"; $l.Description = 'Genera audiolibros con Kokoro para el Noax'
            $l.Save()
        }
        Acceso (Join-Path ([Environment]::GetFolderPath('Programs')) 'Audiolibros.lnk') ''
        $escritorio = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Audiolibros.lnk'
        if ($op.escritorio) { Acceso $escritorio '' } else { Remove-Item $escritorio -ErrorAction SilentlyContinue }
        $inicio = Join-Path ([Environment]::GetFolderPath('Startup')) 'Audiolibros.lnk'
        if ($op.inicio) { Acceso $inicio '--oculto' } else { Remove-Item $inicio -ErrorAction SilentlyContinue }

        # Aparece en Configuración > Aplicaciones, para desinstalarla como cualquier programa.
        $clave = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Audiolibros'
        New-Item -Path $clave -Force | Out-Null
        $valores = @{
            DisplayName = 'Audiolibros'; Publisher = 'Audiolibros'; DisplayVersion = (Get-Date -Format 'yyyy.MM.dd')
            DisplayIcon = "$destino\icono.ico"; InstallLocation = $destino
            UninstallString = "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$destino\desinstalar.ps1`""
        }
        foreach ($k in $valores.Keys) { Set-ItemProperty -Path $clave -Name $k -Value $valores[$k] }
        Set-ItemProperty -Path $clave -Name NoModify -Value 1 -Type DWord
        Set-ItemProperty -Path $clave -Name NoRepair -Value 1 -Type DWord
        $tamano = [int]((Get-ChildItem $destino -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum / 1KB)
        Set-ItemProperty -Path $clave -Name EstimatedSize -Value $tamano -Type DWord

        if (-not $op.sinRed) {
            Paso 'Permiso para que el Noax se conecte (Windows va a preguntar)' 95
            # Si se rechaza el permiso, la app queda instalada igual: se puede dar después con un botón.
            try {
                Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$destino\permitir-red.ps1`""
            } catch {
                $estado.sinPermiso = $true
                Anotar "Permiso de red no dado: $($_.Exception.Message)"
            }
        }

        try {
            $s = New-Object System.Net.Sockets.UdpClient; $s.Connect('192.168.255.255', 1)
            $estado.ip = $s.Client.LocalEndPoint.Address.ToString(); $s.Close()
        } catch {}
        Paso 'Listo' 100
    } catch {
        $estado.error = $_.Exception.Message
        Anotar "ERROR: $($_.Exception.Message)`n$($_.ScriptStackTrace)"
    } finally {
        $estado.fin = $true
    }
}

$reloj = New-Object System.Windows.Forms.Timer
$reloj.Interval = 300
$reloj.Add_Tick({
    $paso.Text = $estado.paso
    $barra.Value = [math]::Min(100, [math]::Max(0, $estado.pct))
    $detalle.Text = $estado.detalle
    if (-not $estado.fin) { return }
    $reloj.Stop()
    if ($estado.error) {
        $paso.Text = 'No se pudo terminar la instalación'
        $detalle.Text = ($estado.error -split "`n")[0]
        if ($Automatico) { $f.Close(); return }
        [System.Windows.Forms.MessageBox]::Show("No se pudo terminar la instalación:`n`n$($estado.error)`n`nDetalle en: $($estado.registro)`n`nRevisa la conexión a internet y vuelve a abrir el instalador: sigue desde donde quedó.", 'Audiolibros', 'OK', 'Error') | Out-Null
        $bCancelar.Text = 'Cerrar'; $bCancelar.Enabled = $true
        return
    }
    $paso.Text = 'Audiolibros quedó instalado'
    $detalle.Text = "En el Noax: abre el navegador y entra a http://$($estado.ip):8765 para bajar la app." +
        "`r`nLas dos apps se encuentran solas por el Wi-Fi."
    if ($estado.sinPermiso) {
        $paso.Text = 'Instalado, pero falta el permiso de red'
        $detalle.Text = 'Sin ese permiso el Noax no puede conectarse. Toca "Dar permiso de red" y responde Sí cuando Windows pregunte.'
        $bRed = New-Object System.Windows.Forms.Button
        $bRed.Text = 'Dar permiso de red'; $bRed.Location = New-Object System.Drawing.Point(28, 415); $bRed.Size = New-Object System.Drawing.Size(170, 36)
        $bRed.Add_Click({
            try {
                Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$destino\permitir-red.ps1`""
                $paso.Text = 'Audiolibros quedó instalado'
                $detalle.Text = "Permiso dado. En el Noax: abre el navegador y entra a http://$($estado.ip):8765 para bajar la app."
                $bRed.Visible = $false
            } catch { $detalle.Text = 'Windows no dio el permiso. Vuelve a tocar el botón y responde Sí.' }
        })
        $f.Controls.Add($bRed)
    }
    $bInstalar.Text = 'Abrir Audiolibros'; $bInstalar.Width = 150; $bInstalar.Left = 282; $bInstalar.Enabled = $true
    $bCancelar.Text = 'Cerrar'; $bCancelar.Enabled = $true
    if ($Automatico) { $bInstalar.PerformClick() }
})

$bInstalar.Add_Click({
    if ($bInstalar.Text -eq 'Abrir Audiolibros') {
        Start-Process (Join-Path $destino '.venv\Scripts\pythonw.exe') -ArgumentList "`"$destino\Audiolibros.pyw`"" -WorkingDirectory $destino
        $f.Close(); return
    }
    $bInstalar.Enabled = $false; $bCancelar.Enabled = $false
    foreach ($c in $cEscritorio, $cInicio, $cTraductor) { $c.Enabled = $false }
    $barra.Visible = $true
    $op = @{ escritorio = $cEscritorio.Checked; inicio = $cInicio.Checked; traductor = $cTraductor.Checked; sinRed = [bool]$SinRed }
    $ps = [powershell]::Create()
    [void]$ps.AddScript($trabajo).AddArgument($estado).AddArgument($origen).AddArgument($destino).AddArgument($op)
    [void]$ps.BeginInvoke()
    $reloj.Start()
})

# Abierto desde un proceso oculto (la línea de PowerShell), Windows crea la ventana escondida:
# se vuelve a mostrar y se trae al frente.
$f.Add_Shown({ $f.Hide(); $f.Show(); $f.TopMost = $true; $f.Activate(); $f.TopMost = $false })
if ($Automatico) { $f.Add_Shown({ $bInstalar.PerformClick() }) }
[void]$f.ShowDialog()
