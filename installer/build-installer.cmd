@echo off
rem Pravi Windows instaler Papirco-a: target\installer\PapircoSetup.exe
rem Upotreba (iz foldera projekta):  installer\build-installer.cmd [verzija] [putanja do mvn.cmd] [-SkipTests]
rem   npr.  installer\build-installer.cmd 3.0 "C:\alati\maven\bin\mvn.cmd" -SkipTests
rem jlink i jpackage pokrece cmd, a ne PowerShell skript: na nekim racunarima zastita Windows-a ne dozvoljava programu
rem koga je pokrenuo PowerShell skript da upise ucrtbase.dll (vidi build-installer.ps1).
setlocal
set "HERE=%~dp0"
set "B=%HERE%..\target\installer"
set "VER=%~1"
if "%VER%"=="" set "VER=3.0"
set "MVN=%~2"
if "%MVN%"=="" set "MVN=mvn"
set "SKIP=%~3"

set "JL=jlink"
set "JP=jpackage"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\jlink.exe" (
    set "JL=%JAVA_HOME%\bin\jlink.exe"
    set "JP=%JAVA_HOME%\bin\jpackage.exe"
)

powershell -NoProfile -ExecutionPolicy Bypass -File "%HERE%build-installer.ps1" -Stage prepare -Version %VER% -Mvn "%MVN%" %SKIP%
if errorlevel 1 exit /b 1

set /p MODULES=<"%B%\modules.txt"
echo ==^> jlink: sopstvena Java (samo potrebni moduli)
"%JL%" --add-modules %MODULES% --strip-debug --no-man-pages --no-header-files --strip-native-commands --compress=zip-6 --output "%B%\runtime"
if errorlevel 1 exit /b 1

echo ==^> jpackage: Papirco.exe sa sopstvenom Javom
"%JP%" --type app-image --name Papirco --input "%B%\input" --main-jar papirco.jar --main-class ui.Launcher --icon "%B%\papirco.ico" --app-version %VER% --vendor seemovitch --description "Papirco - AI asistent za dokumente" --runtime-image "%B%\runtime" --dest "%B%\image"
if errorlevel 1 exit /b 1

powershell -NoProfile -ExecutionPolicy Bypass -File "%HERE%build-installer.ps1" -Stage package -Version %VER%
if errorlevel 1 exit /b 1
endlocal
