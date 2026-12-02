@echo off
cd /d "%~dp0"
if not exist .venv\Scripts\python.exe py -3 -m venv .venv || goto error
.venv\Scripts\python -m pip install -q -r requirements.txt || goto error
.venv\Scripts\python app.py
pause
exit /b
:error
echo Hace falta Python 3 (python.org) y conexion a internet la primera vez.
pause
