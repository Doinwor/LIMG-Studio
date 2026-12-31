@echo off
setlocal EnableExtensions
set "INST=%LOCALAPPDATA%\LIMGStudio\uninstall.cmd"
if exist "%INST%" (
  call "%INST%"
  exit /b %errorlevel%
)
echo LIMG Studio ne naydena v %LOCALAPPDATA%\LIMGStudio
echo Esli programma ustanovlena v druguyu papku, zapustite uninstall.cmd iz neyo.
pause
