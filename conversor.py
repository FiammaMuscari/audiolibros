"""Convierte capítulos a audio con Kokoro, uno por vez, en un hilo aparte."""

import json
import os
import re
import threading
import time
from collections import deque
from pathlib import Path

import numpy as np

RAIZ = Path(__file__).parent
MODELO = RAIZ / "models" / "kokoro-v1.0.onnx"
VOCES = RAIZ / "models" / "voices-v1.0.bin"
MUESTREO = 24000
COMPRESION = 0.92  # Opus a ~24 kbps: unos 11 MB por hora de audio
PAUSA_PARRAFO = 0.45
PAUSA_TITULO = 1.0

VOCES_DISPONIBLES = [
    {"id": "ef_dora", "nombre": "Dora (español, mujer)", "idioma": "es"},
    {"id": "em_alex", "nombre": "Alex (español, hombre)", "idioma": "es"},
    {"id": "em_santa", "nombre": "Santa (español, hombre)", "idioma": "es"},
    {"id": "af_heart", "nombre": "Heart (inglés EE. UU., mujer)", "idioma": "en"},
    {"id": "af_bella", "nombre": "Bella (inglés EE. UU., mujer)", "idioma": "en"},
    {"id": "am_michael", "nombre": "Michael (inglés EE. UU., hombre)", "idioma": "en"},
    {"id": "bf_emma", "nombre": "Emma (inglés británico, mujer)", "idioma": "en"},
    {"id": "bm_george", "nombre": "George (inglés británico, hombre)", "idioma": "en"},
]
VOZ_POR_IDIOMA = {"es": "ef_dora", "en": "af_heart"}


def codigo_kokoro(voz: str) -> str:
    if voz.startswith(("ef_", "em_")):
        return "es"
    if voz.startswith(("bf_", "bm_")):
        return "en-gb"
    return "en-us"


def trozos(texto: str, maximo: int = 600):
    """Párrafos, y los párrafos largos partidos por oraciones."""
    for parrafo in texto.split("\n\n"):
        parrafo = parrafo.strip()
        if not parrafo:
            continue
        if len(parrafo) <= maximo:
            yield parrafo, True
            continue
        oraciones = re.split(r"(?<=[.!?…;])\s+", parrafo)
        actual = ""
        for oracion in oraciones:
            if actual and len(actual) + len(oracion) > maximo:
                yield actual, False
                actual = ""
            actual = f"{actual} {oracion}".strip()
        if actual:
            yield actual, True


class Conversor:
    def __init__(self, biblioteca: Path):
        self.biblioteca = biblioteca
        self.cola: deque[tuple[str, int]] = deque()
        self.actual: tuple[str, int] | None = None
        self.progreso = 0.0
        self.cancelar_actual = False
        self.error: dict[tuple[str, int], str] = {}
        self.bloqueo = threading.Lock()
        self.hay_trabajo = threading.Event()
        self._kokoro = None
        self.dispositivo = "sin cargar"
        threading.Thread(target=self._trabajar, daemon=True).start()

    # --- cola ---
    def encolar(self, libro_id: str, capitulos: list[int]):
        with self.bloqueo:
            for n in capitulos:
                clave = (libro_id, n)
                self.error.pop(clave, None)
                if clave != self.actual and clave not in self.cola and not self.audio(libro_id, n).exists():
                    self.cola.append(clave)
        self.hay_trabajo.set()

    def cancelar(self, libro_id: str):
        with self.bloqueo:
            self.cola = deque(c for c in self.cola if c[0] != libro_id)
            if self.actual and self.actual[0] == libro_id:
                self.cancelar_actual = True

    def estado(self, libro_id: str, n: int) -> dict:
        clave = (libro_id, n)
        archivo = self.audio(libro_id, n)
        if archivo.exists():
            info = json.loads(archivo.with_suffix(".json").read_text("utf-8"))
            return {"estado": "listo", "bytes": archivo.stat().st_size, "segundos": info["segundos"]}
        with self.bloqueo:
            if clave == self.actual:
                return {"estado": "convirtiendo", "progreso": round(self.progreso, 3)}
            if clave in self.cola:
                return {"estado": "en_cola", "posicion": list(self.cola).index(clave) + 1}
        if clave in self.error:
            return {"estado": "error", "mensaje": self.error[clave]}
        return {"estado": "sin_convertir"}

    def audio(self, libro_id: str, n: int) -> Path:
        return self.biblioteca / libro_id / "audio" / f"{n:03d}.ogg"

    # --- trabajo ---
    def kokoro(self):
        if self._kokoro is None:
            import onnxruntime
            from kokoro_onnx import Kokoro

            if "CUDAExecutionProvider" in onnxruntime.get_available_providers():
                try:
                    onnxruntime.preload_dlls()  # librerías de NVIDIA instaladas con pip
                    # Sin esto kokoro-onnx prueba TensorRT primero, falla y vuelve al procesador.
                    os.environ.setdefault("ONNX_PROVIDER", "CUDAExecutionProvider")
                except Exception:
                    pass
            try:
                self._kokoro = Kokoro(str(MODELO), str(VOCES))
            except Exception:
                # Si la placa de video falla, se usa el procesador.
                os.environ["ONNX_PROVIDER"] = "CPUExecutionProvider"
                self._kokoro = Kokoro(str(MODELO), str(VOCES))
            proveedores = self._kokoro.sess.get_providers()
            self.dispositivo = "placa de video" if "CUDAExecutionProvider" in proveedores else "procesador"
        return self._kokoro

    def _trabajar(self):
        while True:
            self.hay_trabajo.wait()
            with self.bloqueo:
                if not self.cola:
                    self.hay_trabajo.clear()
                    continue
                self.actual = self.cola.popleft()
                self.progreso = 0.0
                self.cancelar_actual = False
            libro_id, n = self.actual
            try:
                self._convertir(libro_id, n)
            except Exception as e:  # un capítulo con error no frena la cola
                self.error[(libro_id, n)] = str(e)
            finally:
                with self.bloqueo:
                    self.actual = None

    def _convertir(self, libro_id: str, n: int):
        import soundfile as sf

        carpeta = self.biblioteca / libro_id
        if not carpeta.exists():
            return
        libro = json.loads((carpeta / "libro.json").read_text("utf-8"))
        capitulo = libro["capitulos"][n - 1]
        texto = (carpeta / "texto" / f"{n:03d}.txt").read_text("utf-8")
        voz = libro["voz"]
        idioma = codigo_kokoro(voz)
        kokoro = self.kokoro()

        destino = self.audio(libro_id, n)
        destino.parent.mkdir(exist_ok=True)
        temporal = destino.with_suffix(".tmp")
        partes = [(t, fin, PAUSA_PARRAFO if fin else 0.08) for t, fin in trozos(texto)]
        simple = lambda s: re.sub(r"\W+", " ", s).strip().lower()
        if not simple(texto[:300]).startswith(simple(capitulo["titulo"])):
            partes.insert(0, (capitulo["titulo"], True, PAUSA_TITULO))
        else:
            partes[0] = (partes[0][0], True, PAUSA_TITULO)
        total = sum(len(p[0]) for p in partes) or 1
        hecho = 0
        muestras = 0
        with sf.SoundFile(
            str(temporal), "w", samplerate=MUESTREO, channels=1,
            format="OGG", subtype="OPUS", compression_level=COMPRESION,
        ) as salida:
            for frase, _, pausa in partes:
                if self.cancelar_actual:
                    break
                if re.search(r"\w", frase):
                    sonido, _ = kokoro.create(frase, voice=voz, speed=1.0, lang=idioma)
                    salida.write(sonido)
                    muestras += len(sonido)
                silencio = np.zeros(int(MUESTREO * pausa), dtype=np.float32)
                salida.write(silencio)
                muestras += len(silencio)
                hecho += len(frase)
                self.progreso = hecho / total
        if self.cancelar_actual:
            temporal.unlink(missing_ok=True)
            return
        destino.with_suffix(".json").write_text(
            json.dumps({"segundos": round(muestras / MUESTREO, 1), "voz": voz, "hecho": time.time()}), "utf-8"
        )
        os.replace(temporal, destino)
