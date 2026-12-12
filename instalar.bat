@echo off
rem Instala todo desde cero: entorno de Python, librerías y el modelo de Kokoro.
cd /d "%~dp0"
if not exist .venv python -m venv .venv
.venv\Scripts\python.exe -m pip install --upgrade pip
.venv\Scripts\python.exe -m pip install -r requirements.txt
if not exist models mkdir models
set BASE=https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.0
if not exist models\kokoro-v1.0.onnx curl.exe -L -o models\kokoro-v1.0.onnx %BASE%/kokoro-v1.0.onnx
if not exist models\voices-v1.0.bin curl.exe -L -o models\voices-v1.0.bin %BASE%/voices-v1.0.bin
echo Listo. Ejecuta iniciar.bat
