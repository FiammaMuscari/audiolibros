@echo off
rem Inicia el servidor de audiolibros en http://localhost:8765
cd /d "%~dp0"
title Audiolibros
.venv\Scripts\python.exe -m uvicorn servidor:app --host 127.0.0.1 --port 8765
