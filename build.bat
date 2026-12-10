@echo off
REM Construit SMP-Launcher-x.y.z.exe en local (Windows). Prérequis : Node 22+, JDK 25, Gradle 9.x dans le PATH.
setlocal
REM Pas de signature de code : evite le telechargement de winCodeSign (liens symboliques refuses sans droits admin).
set CSC_IDENTITY_AUTO_DISCOVERY=false
cd /d "%~dp0"

echo === 1/3 Mod Fabric ===
pushd mod
call gradle build --no-daemon
if errorlevel 1 (
  echo.
  echo [!] Le mod ne compile pas encore : le .exe sera construit SANS le mod. Voir mod\README.md, section "A verifier".
  popd
  goto launcher
)
popd
if not exist launcher\resources\mods mkdir launcher\resources\mods
del /q launcher\resources\mods\*.jar 2>nul
for %%f in (mod\build\libs\smp-companion-*.jar) do (
  echo %%f | findstr /i "sources" >nul || copy /y "%%f" launcher\resources\mods\ >nul
)

:launcher
echo === 2/3 Dependances du launcher ===
pushd launcher
call npm install --no-audit --no-fund || goto fail
echo === 3/3 Tests et .exe ===
call npm test || goto fail
call npm run dist || goto fail
popd
echo.
echo Termine : launcher\dist\SMP-Launcher-*.exe
exit /b 0

:fail
echo Echec de la construction.
exit /b 1
