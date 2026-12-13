@echo off
setlocal
cd /d "%~dp0"
if exist "%ProgramFiles%\Java\jdk-25\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Java\jdk-25"
call gradlew.bat run %*
if errorlevel 1 (
    echo RuneLite launch failed. Check the Gradle messages above.
    pause
    exit /b 1
)
