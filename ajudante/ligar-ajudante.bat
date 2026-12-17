@echo off
rem Liga o ajudante do DeXperience (mouse como toque) no celular conectado pelo adb.
rem Precisa: Depuracao USB ligada no celular e o adb (Android platform-tools) no PC.
rem Um vigia religa o ajudante se ele cair. Depois de reiniciar o celular, rode de novo.

setlocal
set ADB=adb
where adb >nul 2>nul || set ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe

echo Procurando o celular...
"%ADB%" wait-for-device
"%ADB%" push "%~dp0dexperience-vigia.sh" /data/local/tmp/dexperience-vigia.sh >nul
"%ADB%" shell "kill $(cat /data/local/tmp/dexperience-vigia.pid 2>/dev/null) 2>/dev/null; for p in $(pidof app_process); do grep -q centraldex /proc/$p/cmdline && kill $p; done; sleep 1; setsid nohup sh /data/local/tmp/dexperience-vigia.sh </dev/null >/dev/null 2>&1 &"
if errorlevel 1 (
  echo Nao consegui. O celular esta conectado e com a depuracao permitida?
) else (
  echo Ajudante ligado. Pode tirar o cabo.
)
pause
