@echo off
rem Liga o ajudante do DeXperience (mouse como toque) no celular conectado pelo adb.
rem Precisa: Depuracao USB ligada no celular e o adb (Android platform-tools) no PC.
rem Depois de reiniciar o celular ou desligar a depuracao, rode de novo.

setlocal
set ADB=adb
where adb >nul 2>nul || set ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe

echo Procurando o celular...
"%ADB%" wait-for-device
"%ADB%" shell "for p in $(pidof app_process); do grep -q centraldex /proc/$p/cmdline && kill $p; done; sleep 1; CLASSPATH=$(pm path br.neimar.centraldex | cut -d: -f2) nohup app_process / br.neimar.centraldex.helper.Main $(pm list packages -U br.neimar.centraldex | sed 's/.*uid://') >/data/local/tmp/dexperience-ajudante.log 2>&1 &"
if errorlevel 1 (
  echo Nao consegui. O celular esta conectado e com a depuracao permitida?
) else (
  echo Ajudante ligado. Pode tirar o cabo.
)
pause
