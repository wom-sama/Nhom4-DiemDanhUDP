@echo off
setlocal
rem Load Windows PowerShell modules even when started by PowerShell 7 via cmd.
set "PSModulePath="
echo Java 21+ - HTTPS and UDP attendance lab
echo Compiling the local Java project...
set "DEMO_MODE=demo"
for %%c in (online routes frames evidence) do if /i "%~1"=="%%c" set "DEMO_MODE=%%c"
if /i "%~1"=="wifi" set "DEMO_MODE=wifi"
powershell.exe -NoProfile -File "%~dp0classroom\Run-Classroom.ps1" %DEMO_MODE%
set "result=%errorlevel%"
if not "%result%"=="0" echo Demo failed. Do not use previous results.
if /i not "%~1"=="--no-pause" if /i not "%~2"=="--no-pause" pause
exit /b %result%
