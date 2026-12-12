"""Traducción inglés → español sin internet (modelo de Argos Translate con CTranslate2)."""

import re
from pathlib import Path

CARPETA = Path(__file__).parent / "models" / "en_es"


def _buscar_modelo() -> tuple[Path, Path]:
    for spm in CARPETA.rglob("sentencepiece.model"):
        modelo = spm.parent / "model"
        if (modelo / "model.bin").exists():
            return modelo, spm
    raise RuntimeError("Falta el modelo de traducción (models/en_es). Ejecuta instalar.bat.")


class Traductor:
    def __init__(self):
        self._modelo = None
        self._sp = None

    def _cargar(self):
        if self._modelo is None:
            import ctranslate2
            import sentencepiece

            try:
                import onnxruntime

                onnxruntime.preload_dlls()  # carga las librerías de NVIDIA instaladas con pip
            except Exception:
                pass
            ruta, spm = _buscar_modelo()
            self._ruta = ruta
            dispositivo = "cuda" if ctranslate2.get_cuda_device_count() > 0 else "cpu"
            try:
                self._modelo = ctranslate2.Translator(str(ruta), device=dispositivo)
            except Exception:
                self._modelo = ctranslate2.Translator(str(ruta), device="cpu")
            self._sp = sentencepiece.SentencePieceProcessor(model_file=str(spm))

    def _traducir_lote(self, tokens):
        try:
            return self._modelo.translate_batch(tokens, beam_size=2, max_batch_size=32)
        except RuntimeError:
            # Si la placa de video falla, se sigue con el procesador.
            import ctranslate2

            self._modelo = ctranslate2.Translator(str(self._ruta), device="cpu")
            return self._modelo.translate_batch(tokens, beam_size=2, max_batch_size=32)

    def traducir(self, texto: str, al_avanzar=None) -> str:
        """Traduce párrafo por párrafo, de a oraciones. al_avanzar(fraccion) informa el progreso."""
        self._cargar()
        parrafos = texto.split("\n\n")
        total = sum(len(p) for p in parrafos) or 1
        hecho = 0
        salida = []
        for parrafo in parrafos:
            oraciones = [o for o in re.split(r"(?<=[.!?;])\s+", parrafo.strip()) if o]
            if not oraciones:
                continue
            tokens = [self._sp.encode(o, out_type=str)[:400] for o in oraciones]
            resultados = self._traducir_lote(tokens)
            traducidas = [self._sp.decode(r.hypotheses[0]) for r in resultados]
            salida.append(" ".join(t.replace("▁", " ").strip() for t in traducidas))
            hecho += len(parrafo)
            if al_avanzar:
                al_avanzar(hecho / total)
        return "\n\n".join(salida)
