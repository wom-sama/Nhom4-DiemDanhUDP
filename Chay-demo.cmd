@echo off
setlocal
rem Load Windows PowerShell modules even when started by PowerShell 7 via cmd.
set "PSModulePath="
echo Nhom 4 - LTM04 / LTM05 - Java 21+
echo Compiling the local Java project...
powershell.exe -NoProfile -File "%~dp0classroom\Run-Classroom.ps1" demo
set "result=%errorlevel%"
if not "%result%"=="0" echo Demo failed. Do not use previous results.
if /i not "%~1"=="--no-pause" pause
exit /b %result%
