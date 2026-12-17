#!/bin/sh
# Liga o ajudante do DeXperience (mouse como toque) no celular conectado pelo adb.
# Precisa: Depuração USB ligada no celular e o adb (Android platform-tools) no computador.
# Um vigia religa o ajudante se ele cair. Depois de reiniciar o celular, rode de novo.
set -e
echo "Procurando o celular..."
adb wait-for-device
adb push "$(dirname "$0")/dexperience-vigia.sh" /data/local/tmp/dexperience-vigia.sh >/dev/null
adb shell "kill \$(cat /data/local/tmp/dexperience-vigia.pid 2>/dev/null) 2>/dev/null; for p in \$(pidof app_process); do grep -q centraldex /proc/\$p/cmdline && kill \$p; done; sleep 1; setsid nohup sh /data/local/tmp/dexperience-vigia.sh </dev/null >/dev/null 2>&1 &"
echo "Ajudante ligado. Pode tirar o cabo."
