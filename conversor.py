"""Convierte capítulos a audio con Kokoro, uno por vez, en un hilo aparte."""

import json
import os
import re
import threading
import time
from collections import deque
from pathlib import Path

import numpy as np

from pronunciar import para_leer

RAIZ = Path(__file__).parent
MODELO = RAIZ / "models" / "kokoro-v1.0.onnx"
VOCES = RAIZ / "models" / "voices-v1.0.bin"
MUESTREO = 24000
COMPRESION = 0.85  # MP3 a ~32 kbps: unos 14 MB por hora, se reproduce en cualquier Android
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


def etiquetas_id3(titulo: str, album: str, autor: str, pista: int, total: int) -> bytes:
    """Etiqueta ID3v2.3 para que la app de música muestre el libro como un álbum ordenado."""
    def marco(clave: str, valor: str) -> bytes:
        datos = b"\x01" + valor.encode("utf-16")  # UTF-16 con BOM
        return clave.encode() + len(datos).to_bytes(4, "big") + b"\x00\x00" + datos

    cuerpo = marco("TIT2", titulo) + marco("TALB", album) + marco("TRCK", f"{pista}/{total}") + marco("TCON", "Audiobook")
    if autor:
        cuerpo += marco("TPE1", autor) + marco("TPE2", autor)
    largo = len(cuerpo)
    seguro = bytes([(largo >> 21) & 0x7F, (largo >> 14) & 0x7F, (largo >> 7) & 0x7F, largo & 0x7F])
    return b"ID3\x03\x00\x00" + seguro + cuerpo


def codigo_kokoro(voz: str) -> str:
    if voz.startswith(("ef_", "em_")):
        return "es"
    if voz.startswith(("bf_", "bm_")):
        return "en-gb"
    return "en-us"


def trozos(texto: str, maximo: int = 600):
    """Párrafos, y los párrafos largos partidos por oraciones. Devuelve (trozo, fin_de_párrafo, nº de párrafo)."""
    for indice, parrafo in enumerate(texto.split("\n\n")):
        parrafo = parrafo.strip()
        if not parrafo:
            continue
        if len(parrafo) <= maximo:
            yield parrafo, True, indice
            continue
        oraciones = re.split(r"(?<=[.!?…;])\s+", parrafo)
        actual = ""
        for oracion in oraciones:
            if actual and len(actual) + len(oracion) > maximo:
                yield actual, False, indice
                actual = ""
            actual = f"{actual} {oracion}".strip()
        if actual:
            yield actual, True, indice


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
        self._traductor = None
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

    def libro_entero(self, libro: dict) -> Path:
        """Une los MP3 de todos los capítulos en uno solo (se rearma si cambió alguno).

        Los MP3 son de tasa fija y sin encabezado Xing: alcanza con sacar la etiqueta ID3 de cada
        parte y poner una sola al principio."""
        partes = [self.audio(libro["id"], c["n"]) for c in libro["capitulos"]]
        faltan = [c["n"] for c, p in zip(libro["capitulos"], partes) if not p.exists()]
        if faltan:
            raise FileNotFoundError(faltan)
        destino = self.biblioteca / libro["id"] / "audio" / "completo.mp3"
        if destino.exists() and destino.stat().st_mtime >= max(p.stat().st_mtime for p in partes):
            return destino
        temporal = destino.with_suffix(".tmp")
        with open(temporal, "wb") as salida:
            salida.write(etiquetas_id3(libro["titulo"], libro["titulo"], libro.get("autor") or "", 1, 1))
            for parte in partes:
                datos = parte.read_bytes()
                inicio = 0
                if datos[:3] == b"ID3":
                    inicio = 10 + ((datos[6] & 127) << 21 | (datos[7] & 127) << 14 | (datos[8] & 127) << 7 | (datos[9] & 127))
                salida.write(datos[inicio:])
        os.replace(temporal, destino)
        return destino

    def audio(self, libro_id: str, n: int) -> Path:
        return self.biblioteca / libro_id / "audio" / f"{n:03d}.mp3"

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
        titulo = capitulo["titulo"]
        voz = libro["voz"]
        kokoro = self.kokoro()  # también carga las librerías de NVIDIA que usa el traductor
        hacer_traduccion = libro.get("traducir") and libro["idioma"] == "en"
        if hacer_traduccion:
            # Se traduce una vez y se guarda; rehacer el audio no vuelve a traducir.
            traducido = carpeta / "texto_es" / f"{n:03d}.txt"
            if not traducido.exists():
                from traductor import Traductor
                if self._traductor is None:
                    self._traductor = Traductor()
                avance = lambda f: setattr(self, "progreso", 0.25 * f)
                es = self._traductor.traducir(titulo) + "\n\n" + self._traductor.traducir(texto, avance)
                traducido.parent.mkdir(exist_ok=True)
                traducido.write_text(es, "utf-8")
            # Primera línea: el título traducido; el resto, el capítulo.
            titulo, _, texto = traducido.read_text("utf-8").partition("\n\n")
            if not voz.startswith(("ef_", "em_")):
                voz = "ef_dora"
        idioma = codigo_kokoro(voz)
        kokoro = self.kokoro()

        destino = self.audio(libro_id, n)
        destino.parent.mkdir(exist_ok=True)
        temporal = destino.with_suffix(".tmp")
        partes = [(t, i, PAUSA_PARRAFO if fin else 0.08) for t, fin, i in trozos(texto)]
        simple = lambda s: re.sub(r"\W+", " ", s).strip().lower()
        if not simple(texto[:300]).startswith(simple(titulo)):
            partes.insert(0, (titulo, 0, PAUSA_TITULO))
        else:
            partes[0] = (partes[0][0], partes[0][1], PAUSA_TITULO)
        marcas = []  # [segundo, nº de párrafo]: para mostrar la página que se está leyendo
        total = sum(len(p[0]) for p in partes) or 1
        hecho = 0
        base = 0.25 if hacer_traduccion else 0.0
        muestras = 0
        with sf.SoundFile(
            str(temporal), "w", samplerate=MUESTREO, channels=1,
            format="MP3", subtype="MPEG_LAYER_III", compression_level=COMPRESION,
            bitrate_mode="CONSTANT",
        ) as salida:
            for frase, parrafo, pausa in partes:
                if self.cancelar_actual:
                    break
                if not marcas or marcas[-1][1] != parrafo:
                    marcas.append([round(muestras / MUESTREO, 2), parrafo])
                if re.search(r"\w", frase):
                    sonido, _ = kokoro.create(para_leer(frase, idioma), voice=voz, speed=1.0, lang=idioma)
                    salida.write(sonido)
                    muestras += len(sonido)
                silencio = np.zeros(int(MUESTREO * pausa), dtype=np.float32)
                salida.write(silencio)
                muestras += len(silencio)
                hecho += len(frase)
                self.progreso = base + (1 - base) * hecho / total
        if self.cancelar_actual:
            temporal.unlink(missing_ok=True)
            return
        etiqueta = etiquetas_id3(f"{n:02d}. {titulo}", libro["titulo"], libro.get("autor", ""), n, len(libro["capitulos"]))
        cuerpo = temporal.read_bytes()
        temporal.write_bytes(etiqueta + cuerpo)
        destino.with_suffix(".json").write_text(
            json.dumps({"segundos": round(muestras / MUESTREO, 1), "voz": voz,
                        "traducido": bool(hacer_traduccion), "hecho": time.time(), "marcas": marcas}), "utf-8"
        )
        os.replace(temporal, destino)
