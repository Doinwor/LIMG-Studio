@echo off
setlocal
cd /d %~dp0
if not exist out mkdir out

set "JAVAC="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" set "JAVAC=%JAVA_HOME%\bin\javac.exe"
if not defined JAVAC for /f "delims=" %%J in ('where javac.exe 2^>nul') do if not defined JAVAC set "JAVAC=%%J"
if not defined JAVAC (
  for /d %%D in ("%ProgramFiles%\Java\jdk*" "%ProgramFiles(x86)%\Java\jdk*" "%ProgramFiles%\Eclipse Adoptium\jdk*" "%ProgramFiles(x86)%\Eclipse Adoptium\jdk*" "%ProgramFiles%\AdoptOpenJDK\jdk*" "%ProgramFiles(x86)%\AdoptOpenJDK\jdk*") do (
    if not defined JAVAC if exist "%%~D\bin\javac.exe" set "JAVAC=%%~D\bin\javac.exe"
  )
)
if not defined JAVAC (
  echo.
  echo JDK not found. Install JDK 8 or newer, or set JAVA_HOME.
  echo.
  pause
  exit /b 1
)
for %%J in ("%JAVAC%") do set "JAVABIN=%%~dpJ"

del /q /s out\limgstudio\*.class >nul 2>&1
dir /s /b src\*.java > sources.txt
if errorlevel 1 (
  echo BUILD FAILED: sources not found
  exit /b 1
)

rem Target Java 8 bytecode (class version 52): runs on 32-bit and 64-bit JRE 8+ (Windows 7 - Windows 11)
"%JAVAC%" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d out @sources.txt
if errorlevel 1 (
  echo.
  echo BUILD FAILED
  echo.
  pause
  exit /b 1
)

echo Main-Class: limgstudio.StudioApp> manifest.txt
if exist LIMGStudio.jar del /q LIMGStudio.jar >nul 2>&1
"%JAVABIN%jar.exe" cfm LIMGStudio.jar manifest.txt -C out .
if errorlevel 1 (
  "%JAVABIN%jar.exe" cfm LIMGStudio_new.jar manifest.txt -C out .
  if errorlevel 1 (
    echo.
    echo BUILD FAILED: cannot create LIMGStudio.jar
    echo.
    pause
    exit /b 1
  )
  echo BUILD OK: classes compiled, but LIMGStudio.jar is locked by a running app.
  echo New jar saved as LIMGStudio_new.jar - close LIMG Studio and replace LIMGStudio.jar.
  exit /b 0
)
echo BUILD OK: LIMGStudio.jar (Java 8 compatible)
