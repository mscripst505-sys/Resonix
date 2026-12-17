#!/bin/bash
# Recorre la app y toma capturas. Busca los botones por texto con uiautomator.
tocar() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local b
  b=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "$1" | grep -o 'bounds="[^"]*"' | head -1 | grep -o '[0-9]\+')
  if [ -z "$b" ]; then echo "No encontré: $1"; return 1; fi
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  sleep 2
}
foto() { adb exec-out screencap -p > "captura_$1.png" || true; }

foto 1_ecualizador
tocar 'content-desc="Encender o apagar el ecualizador"'
tocar 'text="Bajos extremos"'
sleep 2; foto 2_ecualizador_bajos
tocar 'content-desc="Karaoke"' || tocar 'text="Karaoke"'
sleep 1; foto 3_karaoke
# Esperar a que termine la separación que lanzó la autoprueba
for i in $(seq 1 60); do
  adb logcat -d -s Resonix:* | grep -q "Separación lista\|Error al separar" && break
  sleep 2
done
sleep 2; foto 4_karaoke_lista
tocar 'text="Solo pista"' && sleep 3 && foto 5_reproduciendo
adb shell cmd statusbar expand-notifications; sleep 3; foto 6_notificaciones
adb shell cmd statusbar collapse; sleep 1
tocar 'content-desc="Detener"'
# Elegir una canción de la música del teléfono, empezar a separar y cancelar
tocar 'text="Elegir canción"' && sleep 2 && foto 7_tu_musica
tocar 'text="Prueba Resonix"' && foto 8_elegida
tocar 'text="Separar voz y pista"'; sleep 1; foto 9_separando
# Canción de 3 minutos: cancelar mientras la lee, y otra vez cuando ya está separando
tocar 'text="Elegir canción"' && tocar 'text="Prueba larga"'
tocar 'text="Separar voz y pista"'; foto 10_leyendo
tocar 'text="Cancelar"'; sleep 3; foto 11_cancelado_leyendo
tocar 'text="Separar voz y pista"'; sleep 12; foto 12_separando_larga
tocar 'text="Cancelar"'; sleep 4; foto 13_cancelado_separando
adb logcat -d -s Resonix:* | grep -c "Separación lista" | sed 's/^/SEPARACIONES_TERMINADAS=/' 
exit 0
