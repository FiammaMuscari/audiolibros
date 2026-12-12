"""Arma el instalador de la app de PC en UN solo archivo: "Instalar-Audiolibros.cmd".

El .cmd lleva adentro un zip con la app (en base64, después de la marca ::DATOS::). Al abrirlo con
doble clic, PowerShell lee el propio archivo, saca el zip a una carpeta temporal y abre el
instalador con ventana. No es un .exe: Windows bloquea los .exe sin firma digital paga.

Uso: python paquete.py <app.zip> <Instalar-Audiolibros.cmd>
"""

import base64
import sys
import tempfile
import zipfile
from pathlib import Path

CABECERA = r"""@echo off
rem Instalador de Audiolibros para PC: este unico archivo lleva todo. Doble clic para instalar.
powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -Command "$f = $env:AUDIOLIBROS_ESTE; $t = Join-Path $env:TEMP 'Audiolibros-instalador'; if (Test-Path $t) { Remove-Item $t -Recurse -Force }; New-Item -ItemType Directory $t | Out-Null; $s = [IO.File]::ReadAllText($f); $i = $s.LastIndexOf('::DATOS::'); [IO.File]::WriteAllBytes((Join-Path $t 'app.zip'), [Convert]::FromBase64String($s.Substring($i + 9))); Add-Type -AssemblyName System.IO.Compression.FileSystem; [IO.Compression.ZipFile]::ExtractToDirectory((Join-Path $t 'app.zip'), $t); & (Join-Path $t 'Audiolibros\instalador.ps1')"
exit /b
"""

# Las partes que no van: el entorno, los modelos (se bajan al instalar), lo generado.
FUERA = {".venv", "models", "biblioteca", "dist", ".git", "__pycache__", "obra"}


def zip_de_carpeta(raiz: Path, destino: Path) -> Path:
    """Zip de una instalación (para cuando no hay uno armado con empaquetar.ps1)."""
    with zipfile.ZipFile(destino, "w", zipfile.ZIP_DEFLATED) as z:
        for f in raiz.rglob("*"):
            partes = f.relative_to(raiz).parts
            if f.is_file() and not FUERA.intersection(partes) and f.suffix not in (".log", ".keystore", ".tmp", ".idsig"):
                z.write(f, Path("Audiolibros", *partes))
    return destino


def cmd_de_zip(zip_app: Path, destino: Path) -> Path:
    datos = base64.b64encode(zip_app.read_bytes()).decode("ascii")
    lineas = [datos[i:i + 100] for i in range(0, len(datos), 100)]
    # %~f0 (la ruta del propio .cmd) va por una variable: así no se rompe con comillas en la ruta.
    cabecera = CABECERA.replace("powershell -NoProfile", 'set "AUDIOLIBROS_ESTE=%~f0"\r\npowershell -NoProfile', 1)
    texto = cabecera.replace("\r\n", "\n").replace("\n", "\r\n") + "::DATOS::\r\n" + "\r\n".join(lineas) + "\r\n"
    destino.write_bytes(texto.encode("ascii"))
    return destino


def cmd_de_carpeta(raiz: Path, destino: Path) -> Path:
    with tempfile.TemporaryDirectory() as t:
        return cmd_de_zip(zip_de_carpeta(raiz, Path(t) / "app.zip"), destino)


if __name__ == "__main__":
    print(cmd_de_zip(Path(sys.argv[1]), Path(sys.argv[2])))
