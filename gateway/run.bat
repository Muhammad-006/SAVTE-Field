@echo off
rem Starts the gateway on Windows. The first run sets up its Python packages.
cd /d "%~dp0"
if not exist .venv\Scripts\python.exe (
  echo Setting up for the first time. This can take a few minutes.
  py -3 -m venv .venv 2>nul || python -m venv .venv || goto :nopython
  .venv\Scripts\python -m pip install -q -r requirements.txt || goto :failed
)
.venv\Scripts\python -m savte_gateway %*
goto :eof
:nopython
echo Python 3.11 or newer is needed. Install it from python.org and run this again.
pause
goto :eof
:failed
echo The packages could not be installed. Check the internet connection, delete the .venv folder and run this again.
pause
