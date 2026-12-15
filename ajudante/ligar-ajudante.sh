#!/bin/sh
# Liga o ajudante do DeXperience (mouse como toque) no celular conectado pelo adb.
# Precisa: Depuração USB ligada no celular e o adb (Android platform-tools) no computador.
# Depois de reiniciar o celular ou desligar a depuração, rode de novo.
set -e
echo "Procurando o celular..."
adb wait-for-device
adb shell "for p in \$(pidof app_process); do grep -q centraldex /proc/\$p/cmdline && kill \$p; done; sleep 1; CLASSPATH=\$(pm path br.neimar.centraldex | cut -d: -f2) nohup app_process / br.neimar.centraldex.helper.Main \$(pm list packages -U br.neimar.centraldex | sed 's/.*uid://') >/data/local/tmp/dexperience-ajudante.log 2>&1 &"
echo "Ajudante ligado. Pode tirar o cabo."
