# Compila Audiolibros.apk sin Gradle: javac + d8 + aapt2 + apksigner.
# Necesita: Java 17 y el SDK de Android (platforms;android-28 y build-tools;34.0.0).
# Rutas por defecto: ..\..\audiolibros-herramientas (lo arma instalar-herramientas.ps1).
param(
    [string]$Herramientas = (Join-Path $PSScriptRoot '..\..\audiolibros-herramientas')
)
$ErrorActionPreference = 'Stop'
$Herramientas = (Resolve-Path $Herramientas).Path
$jdk = Get-ChildItem $Herramientas -Directory -Filter 'jdk-17*' | Select-Object -First 1
$env:JAVA_HOME = $jdk.FullName
$env:PATH = "$($jdk.FullName)\bin;$env:PATH"
$sdk = Join-Path $Herramientas 'android-sdk'
$bt = Join-Path $sdk 'build-tools\34.0.0'
$androidJar = Join-Path $sdk 'platforms\android-28\android.jar'

$aqui = $PSScriptRoot
$obra = Join-Path $aqui 'obra'
if (Test-Path $obra) { Remove-Item -Recurse -Force $obra }
New-Item -ItemType Directory -Force "$obra\clases", "$obra\dex", "$obra\res", "$obra\gen" | Out-Null

Write-Host '1/5 Recursos'
& "$bt\aapt2.exe" compile --dir "$aqui\res" -o "$obra\res\recursos.zip"
if ($LASTEXITCODE) { throw 'aapt2 compile fallo' }
& "$bt\aapt2.exe" link -o "$obra\base.apk" -I $androidJar --manifest "$aqui\AndroidManifest.xml" --java "$obra\gen" "$obra\res\recursos.zip"
if ($LASTEXITCODE) { throw 'aapt2 link fallo' }

Write-Host '2/5 Java'
$fuentes = Get-ChildItem "$aqui\src", "$obra\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 8 -nowarn -classpath $androidJar -d "$obra\clases" @fuentes
if ($LASTEXITCODE) { throw 'javac fallo' }

Write-Host '3/5 DEX'
$clases = Get-ChildItem "$obra\clases" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$bt\d8.bat" --release --min-api 21 --lib $androidJar --output "$obra\dex" @clases
if ($LASTEXITCODE) { throw 'd8 fallo' }

Write-Host '4/5 Empaquetar'
Copy-Item "$obra\base.apk" "$obra\sin-firmar.apk"
Push-Location "$obra\dex"
& jar uf "$obra\sin-firmar.apk" classes.dex
Pop-Location
& "$bt\zipalign.exe" -f -p 4 "$obra\sin-firmar.apk" "$obra\alineada.apk"
if ($LASTEXITCODE) { throw 'zipalign fallo' }

Write-Host '5/5 Firmar'
$llave = Join-Path $aqui 'firma.keystore'
if (-not (Test-Path $llave)) {
    & keytool -genkeypair -keystore $llave -storepass audiolibros -keypass audiolibros -alias audiolibros `
        -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Audiolibros' | Out-Null
}
$salida = Join-Path $aqui 'Audiolibros.apk'
& "$bt\apksigner.bat" sign --ks $llave --ks-pass pass:audiolibros --key-pass pass:audiolibros --out $salida "$obra\alineada.apk"
if ($LASTEXITCODE) { throw 'apksigner fallo' }
Write-Host "Listo: $salida"
