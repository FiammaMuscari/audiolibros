"""Servidor de audiolibros: recibe EPUB/PDF, los convierte con Kokoro y sirve el audio."""

import hashlib
import json
import shutil
import tempfile
from pathlib import Path

from fastapi import FastAPI, HTTPException, UploadFile
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from conversor import VOCES_DISPONIBLES, VOZ_POR_IDIOMA, Conversor
from libros import leer_libro

RAIZ = Path(__file__).parent
BIBLIOTECA = RAIZ / "biblioteca"
BIBLIOTECA.mkdir(exist_ok=True)
# Bytes de audio por carácter de texto (Opus ~24 kbps, ~15 caracteres por segundo).
# Se corrige con lo que ya se convirtió de cada libro.
BYTES_POR_CARACTER = 210
CARACTERES_POR_SEGUNDO = 15.5

app = FastAPI()
conversor = Conversor(BIBLIOTECA)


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
    return {**libro, "capitulos": capitulos, "listos": listos}


def resumen(libro: dict) -> dict:
    listos = sum(conversor.audio(libro["id"], c["n"]).exists() for c in libro["capitulos"])
    return {k: libro[k] for k in ("id", "titulo", "autor", "idioma", "voz")} | {
        "total": len(libro["capitulos"]),
        "listos": listos,
    }


@app.get("/api/estado")
def estado():
    return {
        "dispositivo": conversor.dispositivo,
        "en_cola": len(conversor.cola),
        "convirtiendo": conversor.actual is not None,
    }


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
        datos = leer_libro(temporal)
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


@app.get("/api/libros/{libro_id}/audio/{n}")
def audio(libro_id: str, n: int):
    archivo = conversor.audio(libro_id, n)
    if not archivo.exists():
        raise HTTPException(404, "Ese capítulo todavía no está convertido.")
    return FileResponse(archivo, media_type="audio/ogg", headers={"Cache-Control": "no-store"})


@app.middleware("http")
async def sin_cache_para_la_app(peticion, siguiente):
    respuesta = await siguiente(peticion)
    if not peticion.url.path.startswith("/api/"):
        respuesta.headers["Cache-Control"] = "no-cache"
    return respuesta


app.mount("/", StaticFiles(directory=RAIZ / "web", html=True), name="web")
