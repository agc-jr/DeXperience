#!/system/bin/sh
# Vigia do ajudante do DeXperience: se o ajudante cair, liga de novo em 3 s
# e anota no registro a hora e o motivo (código de saída ou sinal).
LOG=/data/local/tmp/dexperience-ajudante.log
APP_UID=$(pm list packages -U br.neimar.centraldex | sed 's/.*uid://')
agora() { date '+%d/%m %H:%M:%S'; }
# Só um vigia: o anterior (se houver) sai, e o número deste fica guardado.
PIDF=/data/local/tmp/dexperience-vigia.pid
[ -f "$PIDF" ] && kill "$(cat "$PIDF")" 2>/dev/null
echo $$ > "$PIDF"
echo "$(agora) vigia ligado (pid $$)" >> "$LOG"
while :; do
  # O registro não cresce sem fim: guarda as últimas linhas.
  if [ "$(stat -c %s "$LOG" 2>/dev/null || echo 0)" -gt 200000 ]; then
    tail -n 500 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
  fi
  echo "$(agora) ajudante ligando" >> "$LOG"
  CLASSPATH=$(pm path br.neimar.centraldex | cut -d: -f2) \
    app_process / br.neimar.centraldex.helper.Main "$APP_UID" </dev/null >> "$LOG" 2>&1
  rc=$?
  if [ $rc -gt 128 ]; then motivo="sinal $((rc - 128))"; else motivo="código $rc"; fi
  echo "$(agora) ajudante saiu ($motivo), religando em 3 s" >> "$LOG"
  sleep 3
done
