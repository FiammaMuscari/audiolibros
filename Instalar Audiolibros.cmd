@echo off
rem Doble clic: abre el instalador de Audiolibros (ventana con botones, sin consola).
start "" powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "%~dp0instalador.ps1"
