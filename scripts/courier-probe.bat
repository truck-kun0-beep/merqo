@echo off
powershell -ExecutionPolicy Bypass -File "%~dp0courier-probe.ps1" %*
exit /b %ERRORLEVEL%
