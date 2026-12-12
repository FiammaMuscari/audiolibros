"""Arranca el servidor sin ventana (pythonw). Lo usa el acceso directo de Inicio de Windows."""

import os
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent
os.chdir(RAIZ)
sys.path.insert(0, str(RAIZ))
registro = open(RAIZ / "servidor.log", "a", encoding="utf-8", buffering=1)
sys.stdout = sys.stderr = registro

import uvicorn  # noqa: E402

uvicorn.run("servidor:app", host="0.0.0.0", port=8765, log_level="warning")
