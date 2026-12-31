@echo off
setlocal EnableExtensions
cd /d "%~dp0"
echo Starting LIMG Studio...

set "JAVA_EXE="
set "SYS_JAVA_EXE="

rem 1) Bundled portable runtime (preferred: compatible Temurin/OpenJDK) - ONLY if complete
if exist "%~dp0runtime\jre8\bin\java.exe" if exist "%~dp0runtime\jre8\bin\jli.dll" if exist "%~dp0runtime\jre8\bin\client\jvm.dll" if exist "%~dp0runtime\jre8\lib\rt.jar" if exist "%~dp0runtime\jre8\lib\i386\jvm.cfg" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"
if not defined JAVA_EXE if exist "%~dp0runtime\jre8\bin\java.exe" if exist "%~dp0runtime\jre8\bin\jli.dll" if exist "%~dp0runtime\jre8\bin\client\jvm.dll" if exist "%~dp0runtime\jre8\lib\rt.jar" if exist "%~dp0runtime\jre8\lib\amd64\jvm.cfg" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"
if not defined JAVA_EXE if exist "%~dp0runtime\jre8\bin\java.exe" if exist "%~dp0runtime\jre8\bin\jli.dll" if exist "%~dp0runtime\jre8\bin\client\jvm.dll" if exist "%~dp0runtime\jre8\lib\rt.jar" if exist "%~dp0runtime\jre8\lib\jvm.cfg" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"

rem If bundled runtime exists but is damaged/incomplete, repair it automatically
if not defined JAVA_EXE if exist "%~dp0runtime\jre8" if exist "%~dp0tools\ensure-java.vbs" (
  echo Bundled Java runtime is incomplete - repairing...
  cscript //nologo "%~dp0tools\ensure-java.vbs"
  if exist "%~dp0runtime\jre8\bin\java.exe" if exist "%~dp0runtime\jre8\bin\jli.dll" if exist "%~dp0runtime\jre8\bin\client\jvm.dll" if exist "%~dp0runtime\jre8\lib\rt.jar" if exist "%~dp0runtime\jre8\lib\i386\jvm.cfg" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"
)

rem 2) JAVA_HOME
if not defined JAVA_EXE if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "SYS_JAVA_EXE=%JAVA_HOME%\bin\java.exe"

rem 3) PATH
if not defined JAVA_EXE if not defined SYS_JAVA_EXE for /f "delims=" %%J in ('where java.exe 2^>nul') do if not defined SYS_JAVA_EXE set "SYS_JAVA_EXE=%%J"

rem 4) Registry (64-bit + 32-bit WOW6432Node + HKCU)
if not defined JAVA_EXE if not defined SYS_JAVA_EXE (
  for /f "tokens=2,*" %%A in ('reg query "HKLM\SOFTWARE\JavaSoft\Java Runtime Environment" /s /v JavaHome 2^>nul ^| findstr /i "JavaHome"') do (
    if not defined SYS_JAVA_EXE if exist "%%~B\bin\java.exe" set "SYS_JAVA_EXE=%%~B\bin\java.exe"
  )
)
if not defined JAVA_EXE if not defined SYS_JAVA_EXE (
  for /f "tokens=2,*" %%A in ('reg query "HKLM\SOFTWARE\WOW6432Node\JavaSoft\Java Runtime Environment" /s /v JavaHome 2^>nul ^| findstr /i "JavaHome"') do (
    if not defined SYS_JAVA_EXE if exist "%%~B\bin\java.exe" set "SYS_JAVA_EXE=%%~B\bin\java.exe"
  )
)
if not defined JAVA_EXE if not defined SYS_JAVA_EXE (
  for /f "tokens=2,*" %%A in ('reg query "HKCU\Software\JavaSoft\Java Runtime Environment" /s /v JavaHome 2^>nul ^| findstr /i "JavaHome"') do (
    if not defined SYS_JAVA_EXE if exist "%%~B\bin\java.exe" set "SYS_JAVA_EXE=%%~B\bin\java.exe"
  )
)

rem 5) Common install locations, including 32-bit Java 8
if not defined JAVA_EXE if not defined SYS_JAVA_EXE (
  for %%J in (
    "%ProgramFiles(x86)%\Common Files\Oracle\Java\java8path\java.exe"
    "%ProgramFiles%\Common Files\Oracle\Java\java8path\java.exe"
  ) do if not defined SYS_JAVA_EXE if exist %%~J set "SYS_JAVA_EXE=%%~J"
)
if not defined JAVA_EXE if not defined SYS_JAVA_EXE (
  for /d %%D in ("%ProgramFiles(x86)%\Java\jre*" "%ProgramFiles%\Java\jre*" "%ProgramFiles(x86)%\Java\jdk*" "%ProgramFiles%\Java\jdk*" "%ProgramFiles(x86)%\Eclipse Adoptium\jre*" "%ProgramFiles%\Eclipse Adoptium\jre*" "%ProgramFiles(x86)%\Eclipse Adoptium\jdk*" "%ProgramFiles%\Eclipse Adoptium\jdk*" "%ProgramFiles(x86)%\AdoptOpenJDK\jre*" "%ProgramFiles%\AdoptOpenJDK\jre*") do (
    if not defined SYS_JAVA_EXE if exist "%%~D\bin\java.exe" set "SYS_JAVA_EXE=%%~D\bin\java.exe"
  )
)

rem 6) On Windows 7, prefer recommended Temurin JRE 8 runtime (avoids crashes in some system Oracle JREs)
if not defined JAVA_EXE (
  for /f "tokens=4-5 delims=. " %%i in ('ver') do set WINVER=%%i.%%j
)
if not defined JAVA_EXE if "%WINVER%"=="6.1" if exist "%~dp0tools\ensure-java.vbs" (
  echo Windows 7 detected. Preparing recommended 32-bit Java 8 runtime...
  cscript //nologo "%~dp0tools\ensure-java.vbs"
  if exist "%~dp0runtime\jre8\bin\java.exe" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"
)

rem 7) If no Java at all, download recommended runtime
if not defined JAVA_EXE if not defined SYS_JAVA_EXE if exist "%~dp0tools\ensure-java.vbs" (
  echo Java not found. Preparing 32-bit Java 8...
  cscript //nologo "%~dp0tools\ensure-java.vbs"
  if exist "%~dp0runtime\jre8\bin\java.exe" set "JAVA_EXE=%~dp0runtime\jre8\bin\java.exe"
)

if not defined JAVA_EXE if defined SYS_JAVA_EXE set "JAVA_EXE=%SYS_JAVA_EXE%"

rem Guard against stale/nonexistent paths
if defined JAVA_EXE if not exist "%JAVA_EXE%" (
  set "JAVA_EXE="
  if defined SYS_JAVA_EXE if exist "%SYS_JAVA_EXE%" set "JAVA_EXE=%SYS_JAVA_EXE%"
)

if not defined JAVA_EXE (
  echo.
  echo Java not found and automatic setup failed.
  echo Install 32-bit JRE 8 for Windows 7, or Java 8+ for Windows 8-11.
  echo You can also place JRE zip as: "%~dp0runtime\jre8-download.zip" and run again.
  echo Manual download: https://adoptium.net/temurin/releases/?version=8^&os=windows^&arch=x86^&package=jre
  echo.
  pause
  exit /b 1
)

for %%J in ("%JAVA_EXE%") do set "JAVA_EXE=%%~fJ"
if not exist "%JAVA_EXE%" (
  echo.
  echo Java not found: %JAVA_EXE%
  echo.
  pause
  exit /b 1
)
"%JAVA_EXE%" -version >nul 2>&1
if errorlevel 1 (
  if defined SYS_JAVA_EXE if not "%SYS_JAVA_EXE%"=="%JAVA_EXE%" (
    echo Selected Java is broken, trying system Java: %SYS_JAVA_EXE%
    set "JAVA_EXE=%SYS_JAVA_EXE%"
    "%JAVA_EXE%" -version >nul 2>&1
  )
)
if errorlevel 1 (
  echo.
  echo Java is damaged or cannot start: %JAVA_EXE%
  echo Run install.cmd to repair the bundled Java 8 runtime.
  echo.
  pause
  exit /b 1
)
echo Using Java: %JAVA_EXE%

if not exist "%~dp0LIMGStudio.jar" (
  echo.
  echo LIMGStudio.jar not found in %~dp0
  echo.
  pause
  exit /b 1
)

rem -Dsun.java2d.d3d=false avoids Direct3D rendering issues on old drivers / RDP / virtual GPUs
"%JAVA_EXE%" -Dsun.java2d.d3d=false -jar "%~dp0LIMGStudio.jar" %*
if errorlevel 1 (
  echo.
  echo LIMG Studio exited with an error. See the message above.
  echo.
  pause
)
