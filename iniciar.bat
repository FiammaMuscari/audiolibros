@echo off
rem Abre Audiolibros para PC (o muestra su ventana si ya está abierta).
cd /d "%~dp0"
start "" .venv\Scripts\pythonw.exe Audiolibros.pyw
