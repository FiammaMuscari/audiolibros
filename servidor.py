"""Servidor de audiolibros: recibe EPUB/PDF, los convierte con Kokoro y sirve el audio."""

import hashlib
import json
import shutil
import tempfile
import time
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, HTMLResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from conversor import VOCES_DISPONIBLES, VOZ_POR_IDIOMA, Conversor
from libros import leer_libro

RAIZ = Path(__file__).parent
BIBLIOTECA = RAIZ / "biblioteca"
BIBLIOTECA.mkdir(exist_ok=True)
# Bytes de audio por carácter de texto (MP3 ~32 kbps, ~15 caracteres por segundo).
# Se corrige con lo que ya se convirtió de cada libro.
BYTES_POR_CARACTER = 260
CARACTERES_POR_SEGUNDO = 15.5

app = FastAPI()
conversor = Conversor(BIBLIOTECA)
PUERTO = 8765
PUERTO_AVISO = 8766
# Para la ventana de la app de Windows
ultimo_dispositivo: dict = {}          # {"ip": ..., "cuando": time.time()}
pedir_ventana = __import__("threading").Event()  # otra copia de la app pidió mostrar la ventana


def responder_busquedas():
    """El Aura6 manda "audiolibros?" a toda la red Wi-Fi y la compu contesta con su puerto."""
    import socket

    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        s.bind(("0.0.0.0", PUERTO_AVISO))
    except OSError:
        return
    while True:
        try:
            datos, origen = s.recvfrom(256)
            if datos.strip() == b"audiolibros?":
                respuesta = json.dumps({"nombre": socket.gethostname(), "puerto": PUERTO})
                s.sendto(respuesta.encode(), origen)
        except OSError:
            pass


@app.on_event("startup")
def al_iniciar():
    import threading

    threading.Thread(target=responder_busquedas, daemon=True).start()


def cargar(libro_id: str) -> dict:
    archivo = BIBLIOTECA / libro_id / "libro.json"
    if not archivo.exists():
        raise HTTPException(404, "Ese libro no está en la biblioteca.")
    return json.loads(archivo.read_text("utf-8"))


def guardar(libro: dict):
    (BIBLIOTECA / libro["id"] / "libro.json").write_text(json.dumps(libro, ensure_ascii=False, indent=1), "utf-8")


def detalle(libro: dict) -> dict:
    capitulos = []
    hechos_bytes = hechos_caracteres = hechos_segundos = 0
    for c in libro["capitulos"]:
        estado = conversor.estado(libro["id"], c["n"])
        if estado["estado"] == "listo":
            hechos_bytes += estado["bytes"]
            hechos_segundos += estado["segundos"]
            hechos_caracteres += c["caracteres"]
        capitulos.append({**c, **estado})
    por_caracter = hechos_bytes / hechos_caracteres if hechos_caracteres > 5000 else BYTES_POR_CARACTER
    por_segundo = hechos_caracteres / hechos_segundos if hechos_caracteres > 5000 else CARACTERES_POR_SEGUNDO
    for c in capitulos:
        if c["estado"] != "listo":
            c["bytes_estimados"] = round(c["caracteres"] * por_caracter)
            c["segundos_estimados"] = round(c["caracteres"] / por_segundo)
    listos = sum(c["estado"] == "listo" for c in capitulos)
    # El libro entero en un solo archivo: lo que ya está hecho más lo que falta estimado.
    entero = sum(c.get("bytes", 0) if c["estado"] == "listo" else c.get("bytes_estimados", 0) for c in capitulos)
    return {**libro, "capitulos": capitulos, "listos": listos, "entero_bytes": entero,
            "entero_listo": listos == len(capitulos)}


def resumen(libro: dict) -> dict:
    listos = sum(conversor.audio(libro["id"], c["n"]).exists() for c in libro["capitulos"])
    return {k: libro[k] for k in ("id", "titulo", "autor", "idioma", "voz")} | {
        "traducir": libro.get("traducir", False),
        "total": len(libro["capitulos"]),
        "listos": listos,
    }


@app.get("/api/estado")
def estado():
    actual = conversor.actual
    trabajo = None
    if actual:
        try:
            libro = cargar(actual[0])
            trabajo = {"libro": libro["titulo"], "n": actual[1], "total": len(libro["capitulos"]),
                       "capitulo": libro["capitulos"][actual[1] - 1]["titulo"], "progreso": round(conversor.progreso, 3)}
        except Exception:
            pass
    return {
        "app": "audiolibros",
        "dispositivo": conversor.dispositivo,
        "en_cola": len(conversor.cola),
        "convirtiendo": actual is not None,
        "trabajo": trabajo,
        "ultimo_dispositivo": ultimo_dispositivo or None,
    }


@app.post("/api/ventana")
def mostrar_ventana(peticion: Request):
    """Abrir la app de nuevo (con la app ya andando) muestra su ventana. Solo desde la propia compu."""
    if peticion.client and peticion.client.host in ("127.0.0.1", "::1"):
        pedir_ventana.set()
    return {"ok": True}


@app.get("/api/voces")
def voces():
    return VOCES_DISPONIBLES


@app.get("/api/libros")
def lista():
    libros = []
    for archivo in sorted(BIBLIOTECA.glob("*/libro.json"), key=lambda a: a.stat().st_mtime, reverse=True):
        libros.append(resumen(json.loads(archivo.read_text("utf-8"))))
    return libros


@app.post("/api/libros")
async def subir(archivo: UploadFile):
    nombre = Path(archivo.filename or "libro").name
    if Path(nombre).suffix.lower() not in (".epub", ".pdf"):
        raise HTTPException(400, "Solo se aceptan archivos EPUB o PDF.")
    with tempfile.NamedTemporaryFile(delete=False, suffix=Path(nombre).suffix.lower()) as tmp:
        huella = hashlib.sha256()
        while trozo := await archivo.read(1 << 20):
            huella.update(trozo)
            tmp.write(trozo)
        temporal = Path(tmp.name)
    libro_id = huella.hexdigest()[:12]
    carpeta = BIBLIOTECA / libro_id
    if (carpeta / "libro.json").exists():
        temporal.unlink()
        return detalle(cargar(libro_id))
    try:
        datos = leer_libro(temporal, nombre)
    except ValueError as e:
        temporal.unlink()
        raise HTTPException(400, str(e))
    except Exception:
        temporal.unlink()
        raise HTTPException(400, "No se pudo leer el archivo. ¿Está dañado o protegido con DRM?")
    if not datos["capitulos"]:
        temporal.unlink()
        raise HTTPException(400, "No se encontró texto para leer en este libro.")

    (carpeta / "texto").mkdir(parents=True, exist_ok=True)
    shutil.move(temporal, carpeta / f"original{Path(nombre).suffix.lower()}")
    capitulos = []
    for n, c in enumerate(datos["capitulos"], start=1):
        (carpeta / "texto" / f"{n:03d}.txt").write_text(c["texto"], "utf-8")
        if c.get("paginas"):
            (carpeta / "texto" / f"{n:03d}.paginas.json").write_text(json.dumps(c["paginas"]), "utf-8")
        capitulos.append({"n": n, "titulo": c["titulo"][:120], "caracteres": len(c["texto"])})
    libro = {
        "id": libro_id,
        "titulo": datos["titulo"],
        "autor": datos["autor"],
        "idioma": datos["idioma"],
        "voz": VOZ_POR_IDIOMA[datos["idioma"]],
        "archivo": nombre,
        "capitulos": capitulos,
    }
    guardar(libro)
    return detalle(libro)


@app.get("/api/libros/{libro_id}")
def ver(libro_id: str):
    return detalle(cargar(libro_id))


class Voz(BaseModel):
    voz: str


@app.put("/api/libros/{libro_id}/voz")
def cambiar_voz(libro_id: str, cuerpo: Voz):
    if cuerpo.voz not in {v["id"] for v in VOCES_DISPONIBLES}:
        raise HTTPException(400, "Esa voz no existe.")
    libro = cargar(libro_id)
    libro["voz"] = cuerpo.voz
    guardar(libro)
    return detalle(libro)


class Traducir(BaseModel):
    traducir: bool


@app.put("/api/libros/{libro_id}/traducir")
def cambiar_traduccion(libro_id: str, cuerpo: Traducir):
    """Solo para libros en inglés: el audio sale traducido al español."""
    libro = cargar(libro_id)
    libro["traducir"] = bool(cuerpo.traducir) and libro["idioma"] == "en"
    if libro["traducir"] and not libro["voz"].startswith(("ef_", "em_")):
        libro["voz"] = "ef_dora"
    if not libro["traducir"] and libro["idioma"] == "en" and libro["voz"].startswith(("ef_", "em_")):
        libro["voz"] = VOZ_POR_IDIOMA["en"]
    guardar(libro)
    return detalle(libro)


@app.delete("/api/libros/{libro_id}/audio/{n}")
def rehacer(libro_id: str, n: int):
    """Borra el audio de un capítulo en la compu (por ejemplo, para rehacerlo con otra voz)."""
    archivo = conversor.audio(libro_id, n)
    archivo.unlink(missing_ok=True)
    archivo.with_suffix(".json").unlink(missing_ok=True)
    return detalle(cargar(libro_id))


class Pedido(BaseModel):
    capitulos: list[int]


@app.post("/api/libros/{libro_id}/convertir")
def convertir(libro_id: str, pedido: Pedido):
    libro = cargar(libro_id)
    validos = [n for n in pedido.capitulos if 1 <= n <= len(libro["capitulos"])]
    conversor.encolar(libro_id, sorted(set(validos)))
    return detalle(libro)


@app.post("/api/libros/{libro_id}/cancelar")
def cancelar(libro_id: str):
    conversor.cancelar(libro_id)
    return detalle(cargar(libro_id))


@app.delete("/api/libros/{libro_id}")
def borrar(libro_id: str):
    cargar(libro_id)
    conversor.cancelar(libro_id)
    shutil.rmtree(BIBLIOTECA / libro_id, ignore_errors=True)
    return {"ok": True}


@app.get("/api/libros/{libro_id}/capitulo/{n}")
def lector(libro_id: str, n: int):
    """Para leer mientras se escucha: párrafos, en qué página está cada uno y en qué segundo empieza."""
    cargar(libro_id)
    carpeta = BIBLIOTECA / libro_id
    archivo = conversor.audio(libro_id, n)
    if not archivo.exists():
        raise HTTPException(404, "Ese capítulo todavía no está convertido.")
    info = json.loads(archivo.with_suffix(".json").read_text("utf-8"))
    if info.get("traducido"):
        _, _, texto = (carpeta / "texto_es" / f"{n:03d}.txt").read_text("utf-8").partition("\n\n")
    else:
        texto = (carpeta / "texto" / f"{n:03d}.txt").read_text("utf-8")
    paginas = carpeta / "texto" / f"{n:03d}.paginas.json"
    return {
        "parrafos": [p for p in texto.split("\n\n")],
        "paginas": json.loads(paginas.read_text("utf-8")) if paginas.exists() else None,
        "marcas": info.get("marcas", []),
        "segundos": info["segundos"],
    }


@app.get("/api/libros/{libro_id}/audio/{n}")
def audio(libro_id: str, n: int):
    archivo = conversor.audio(libro_id, n)
    if not archivo.exists():
        raise HTTPException(404, "Ese capítulo todavía no está convertido.")
    return FileResponse(archivo, media_type="audio/mpeg", headers={"Cache-Control": "no-store"})


@app.get("/api/libros/{libro_id}/entero")
def entero(libro_id: str):
    """Todo el libro en un solo MP3 (cuando están todos los capítulos)."""
    libro = cargar(libro_id)
    try:
        archivo = conversor.libro_entero(libro)
    except FileNotFoundError as e:
        raise HTTPException(409, f"Faltan {len(e.args[0])} capítulos por generar.")
    return FileResponse(archivo, media_type="audio/mpeg", headers={"Cache-Control": "no-store"})


def direcciones_propias() -> set:
    """Las direcciones de esta compu: sus pedidos no cuentan como "Aura conectado"."""
    import socket

    propias = {"127.0.0.1", "::1"}
    try:
        propias.update(socket.gethostbyname_ex(socket.gethostname())[2])
    except OSError:
        pass
    return propias


@app.middleware("http")
async def sin_cache_para_la_app(peticion, siguiente):
    cliente = peticion.client.host if peticion.client else ""
    if cliente and cliente not in direcciones_propias():
        ultimo_dispositivo.update(ip=cliente, cuando=time.time())
    respuesta = await siguiente(peticion)
    if not peticion.url.path.startswith("/api/"):
        respuesta.headers["Cache-Control"] = "no-cache"
    return respuesta


APK = RAIZ / "android" / "Audiolibros.apk"
ZIP_PC = RAIZ / "dist" / "Audiolibros-PC.zip"


def origen(peticion: Request) -> str:
    return str(peticion.base_url).rstrip("/")


@app.get("/", response_class=HTMLResponse)
def pagina_de_descarga(peticion: Request):
    """Página para bajar la app desde el navegador del Aura (solo se ve desde el Wi-Fi de casa)."""
    version = time.strftime("%d/%m/%Y %H:%M", time.localtime(APK.stat().st_mtime)) if APK.exists() else "sin compilar"
    linea = f"irm {origen(peticion)}/instalar | iex"
    return (RAIZ / "descarga.html").read_text("utf-8").replace("{version}", version).replace("{instalar}", linea)


# Instalar en otra compu con UNA línea de PowerShell:  irm http://IP:8765/instalar | iex
# Lo que baja PowerShell así no lleva la marca de "descargado de internet", y el control inteligente
# de aplicaciones de Windows no lo bloquea (sí bloquea .exe/.cmd sin firma digital paga).
ARRANQUE = r"""$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Write-Host 'Bajando Audiolibros para PC...'
$t = Join-Path $env:TEMP ('Audiolibros-instalador-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory $t | Out-Null
Invoke-WebRequest '{origen}/descargar/app.zip' -OutFile (Join-Path $t 'app.zip') -UseBasicParsing
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::ExtractToDirectory((Join-Path $t 'app.zip'), $t)
Start-Process powershell -WindowStyle Hidden -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $t 'Audiolibros\instalador.ps1'))
Write-Host 'Listo: se abrio la ventana del instalador. Toca Instalar. Ya puedes cerrar esta ventana azul.'
"""


@app.get("/instalar")
def instalar(peticion: Request):
    from fastapi.responses import PlainTextResponse

    return PlainTextResponse(ARRANQUE.replace("{origen}", origen(peticion)))


@app.get("/descargar/app.zip")
def descargar_app_zip():
    """La app de Windows en zip (la usa la línea de instalación)."""
    from paquete import zip_de_carpeta

    if ZIP_PC.exists():
        return FileResponse(ZIP_PC, media_type="application/zip", filename="Audiolibros-PC.zip")
    destino = zip_de_carpeta(RAIZ, Path(tempfile.gettempdir()) / "Audiolibros-PC.zip")
    return FileResponse(destino, media_type="application/zip", filename="Audiolibros-PC.zip")


@app.get("/descargar/Audiolibros.apk")
def descargar_apk():
    if not APK.exists():
        raise HTTPException(404, "La app todavía no está compilada (android/compilar.ps1).")
    return FileResponse(APK, media_type="application/vnd.android.package-archive", filename="Audiolibros.apk")


# La versión web anterior (para el navegador de un celular) sigue en /web/
app.mount("/web", StaticFiles(directory=RAIZ / "web", html=True), name="web")
