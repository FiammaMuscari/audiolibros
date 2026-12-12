"""Traducción inglés → español sin internet, con CTranslate2.

Usa NLLB-200 1.3B de Meta (models/nllb) si está; si no, el modelo chico de Argos (models/en_es).
Las oraciones que son casi todo fórmula no se traducen: el traductor las rompe.
"""

import re
from pathlib import Path

MODELOS = Path(__file__).parent / "models"
NORMALIZAR = str.maketrans({"–": "-", "—": " - ", "‘": "'", "’": "'", "“": '"', "”": '"', "…": "...", "\u00a0": " "})
SIMBOLOS_MATEMATICOS = set("=+−-×÷*/^√∫∑∏∂∇≈≠≤≥<>±∞πθλμσΔΩαβγδεφψω()[]{}|_")


def es_formula(oracion: str) -> bool:
    """Más símbolos y números que palabras: se deja como está."""
    sin_espacios = re.sub(r"\s", "", oracion)
    if not sin_espacios:
        return True
    palabras = re.findall(r"[A-Za-zÁÉÍÓÚáéíóúñÑ]{3,}", oracion)
    simbolos = sum(ch in SIMBOLOS_MATEMATICOS or ch.isdigit() for ch in sin_espacios)
    return simbolos / len(sin_espacios) > 0.35 or not palabras


ABREVIATURAS = ("Fig.", "Figs.", "Eq.", "Eqs.", "Dr.", "Mr.", "Ms.", "vs.", "al.", "e.g.", "i.e.", "No.",
                "Ref.", "Sec.", "Ch.", "Vol.", "pp.", "approx.")


def dividir_oraciones(parrafo: str) -> list[str]:
    """Corta en oraciones sin cortar en abreviaturas ("Fig. 3") ni en iniciales ("R. Feynman")."""
    partes = [p for p in re.split(r"(?<=[.!?;])\s+(?=[A-Z0-9\"“(])", parrafo.strip()) if p]
    oraciones: list[str] = []
    for p in partes:
        if oraciones and (oraciones[-1].endswith(ABREVIATURAS) or re.search(r"\b[A-Z]\.$", oraciones[-1])):
            oraciones[-1] += " " + p
        else:
            oraciones.append(p)
    return oraciones


class Traductor:
    def __init__(self):
        self._modelo = None
        self._sp = None
        self.nombre = None

    def _cargar(self):
        if self._modelo is not None:
            return
        import ctranslate2
        import sentencepiece

        try:
            import onnxruntime

            onnxruntime.preload_dlls()  # librerías de NVIDIA instaladas con pip
        except Exception:
            pass
        nllb = MODELOS / "nllb"
        if (nllb / "model.bin").exists():
            ruta, spm, self.nombre = nllb, nllb / "sentencepiece.bpe.model", "nllb"
        else:
            spm = next(MODELOS.glob("en_es/**/sentencepiece.model"), None)
            if spm is None:
                raise RuntimeError("Falta el modelo de traducción. Vuelve a ejecutar el instalador.")
            ruta, self.nombre = spm.parent / "model", "argos"
        self._ruta = ruta
        dispositivo = "cuda" if ctranslate2.get_cuda_device_count() > 0 else "cpu"
        try:
            self._modelo = ctranslate2.Translator(str(ruta), device=dispositivo, compute_type="auto")
        except Exception:
            self._modelo = ctranslate2.Translator(str(ruta), device="cpu", compute_type="auto")
        self._sp = sentencepiece.SentencePieceProcessor(model_file=str(spm))

    def _lote(self, oraciones: list[str]) -> list[str]:
        # Signos que el vocabulario del traductor no conoce (salen como "⁇")
        oraciones = [o.translate(NORMALIZAR) for o in oraciones]
        if self.nombre == "nllb":
            fuentes = [["eng_Latn"] + self._sp.encode(o, out_type=str)[:400] + ["</s>"] for o in oraciones]
            opciones = dict(target_prefix=[["spa_Latn"]] * len(fuentes), beam_size=4, max_batch_size=16,
                            repetition_penalty=1.1, max_decoding_length=512)
        else:
            fuentes = [self._sp.encode(o, out_type=str)[:400] for o in oraciones]
            opciones = dict(beam_size=2, max_batch_size=32)
        try:
            resultados = self._modelo.translate_batch(fuentes, **opciones)
        except RuntimeError:
            # Si la placa de video falla (por ejemplo, sin memoria), se sigue con el procesador.
            import ctranslate2

            self._modelo = ctranslate2.Translator(str(self._ruta), device="cpu", compute_type="auto")
            resultados = self._modelo.translate_batch(fuentes, **opciones)
        salida = []
        for r in resultados:
            tokens = r.hypotheses[0]
            if self.nombre == "nllb" and tokens and tokens[0] == "spa_Latn":
                tokens = tokens[1:]
            salida.append(self._sp.decode(tokens).replace("⁇", "").replace("  ", " ").strip())
        return salida

    def traducir(self, texto: str, al_avanzar=None) -> str:
        """Traduce párrafo por párrafo (se mantiene la cantidad de párrafos). al_avanzar(fracción)."""
        self._cargar()
        parrafos = texto.split("\n\n")
        total = sum(len(p) for p in parrafos) or 1
        hecho = 0
        salida = []
        for parrafo in parrafos:
            oraciones = dividir_oraciones(parrafo)
            if not oraciones:
                salida.append(parrafo.strip())
                continue
            a_traducir = [o for o in oraciones if not es_formula(o)]
            traducidas = iter(self._lote(a_traducir)) if a_traducir else iter(())
            salida.append(" ".join(next(traducidas) if not es_formula(o) else o for o in oraciones))
            hecho += len(parrafo)
            if al_avanzar:
                al_avanzar(hecho / total)
        return "\n\n".join(salida)
