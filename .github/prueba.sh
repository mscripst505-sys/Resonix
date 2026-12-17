#!/bin/bash
# Prueba de punta a punta en el teléfono virtual: ecualizador + separación de una mezcla de prueba
P=com.felipe.resonix
D=/sdcard/Android/data/$P/files/prueba
adb install -r -g app/build/outputs/apk/release/*.apk
# Una canción en Música, para probar la lista de música del teléfono
adb push .github/prueba/mezcla.wav "/sdcard/Music/Prueba Resonix.wav" >/dev/null
adb push .github/prueba/larga.m4a "/sdcard/Music/Prueba larga.m4a" >/dev/null
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null 2>&1 || true
adb logcat -c
# La app crea los archivos vacíos (así son suyos) y luego se les escribe el contenido encima
adb shell am start -W -n $P/.MainActivity --ez preparar_prueba true >/dev/null
for i in $(seq 1 20); do sleep 1; adb logcat -d -s Resonix:* | grep -q PREPARADO && break; done
for f in mezcla.wav ref_voz.wav ref_musica.wav; do
  adb exec-in "cat > $D/$f" < .github/prueba/$f
done
adb shell ls -l $D
adb shell am force-stop $P
adb logcat -c
adb shell am start -W -n $P/.MainActivity --ez autoprueba true >/dev/null
for i in $(seq 1 90); do
  sleep 2
  if adb logcat -d -s Resonix:* | grep -q "AUTOPRUEBA_OK\|AUTOPRUEBA_ERROR\|SIN_MEZCLA"; then break; fi
done
echo "=========== RESONIX ==========="
adb logcat -d -s Resonix:* | cut -c 1-300
bash .github/capturas.sh
echo "=========== RESONIX (final) ==========="
adb logcat -d -s Resonix:* | grep -i "separaci\|error" | cut -c 1-300
