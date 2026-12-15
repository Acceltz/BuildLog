#!/usr/bin/env bash
# Pasada de caos de BuildLog en un teléfono virtual: arranca el AVD, instala «BuildLog pruebas», carga datos de prueba,
# corre rondas de monkey con semilla y guarda logcat, cierres, ANR, memoria y capturas FUERA del repo.
#
# Uso (Git Bash):  bash tools/caos.sh [avd] [rondas] [eventos] [semilla inicial]
#   avd      Galaxy_A15_A16 (gama alta, por defecto) o Gama_baja_2GB (gama baja). Uno a la vez.
#   rondas   3 por defecto; eventos 3000 por ronda; semilla inicial 1001 (ronda k usa semilla+k-1: anótala para repetir).
#   CAOS_SERIAL=emulator-5554 bash tools/caos.sh ...   usa un emulador ya encendido (no lo arranca ni lo apaga).
# Repetir una ronda exacta: la misma semilla, los mismos datos de prueba y el mismo APK.
# Resultado: local/pruebas/caos/<fecha>-<avd>/ dentro del repositorio (carpeta ignorada por git; resumen.txt al final).
set -u
export MSYS_NO_PATHCONV=1   # que Git Bash no cambie rutas del teléfono como /sdcard
AVD=${1:-Galaxy_A15_A16}; ROUNDS=${2:-3}; EVENTS=${3:-3000}; SEED0=${4:-1001}
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
ADB="${ADB:-$(command -v adb || echo "$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe")}"
EMU="$RAIZ/local/emulador"                                   # arrancar.sh
BASE="$RAIZ/local/pruebas/caos"
SEMILLA="$BASE/semilla"                                       # informes.db(+wal/shm) y photos/ de prueba (opcional)
APK="$(cd "$(dirname "$0")/.." && pwd -W)/build/outputs/apk/debug/app-debug.apk"   # ruta de Windows (adb es de Windows)
P=co.buildlog.app.debug
OUT="$BASE/$(date +%Y-%m-%d_%H%M)-$AVD"
mkdir -p "$OUT"

# Nunca un teléfono real: siempre -s con un emulator-XXXX.
if [ -n "${CAOS_SERIAL:-}" ]; then S=$CAOS_SERIAL; OWN=0
else
    "$ADB" devices | grep -q '^emulator-' && { echo "Ya hay un emulador encendido: apágalo o usa CAOS_SERIAL (uno a la vez)."; exit 1; }
    S=emulator-5560; OWN=1
    bash "$EMU/arrancar.sh" "$AVD" 5560 &
fi
case "$S" in emulator-*) ;; *) echo "CAOS_SERIAL debe ser emulator-XXXX"; exit 1;; esac
a() { "$ADB" -s "$S" "$@"; }
a wait-for-device
until [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 3; done
echo "== $AVD ($S): Android $(a shell getprop ro.build.version.release | tr -d '\r'), $(a shell wm size | tr -d '\r' | sed 's/.*: //'), RAM $(a shell cat /proc/meminfo | head -1 | awk '{printf "%.1f GB", $2/1048576}')" | tee "$OUT/resumen.txt"

# Instalar desde cero con todos los permisos, sin el aviso de permisos ni el recorrido de la primera vez.
[ -f "$APK" ] || { echo "No está el APK: $APK (./gradlew assembleDebug)"; exit 1; }
a uninstall $P > /dev/null 2>&1
a install -g "$APK" | tail -1
a shell pm path $P > /dev/null || { echo "No se pudo instalar $APK"; exit 1; }
a shell "run-as $P sh -c 'mkdir -p shared_prefs databases files'"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' \
  '<boolean name="permisosInicio" value="true" />' '<boolean name="tourInicio" value="true" />' '</map>' \
  | a exec-in run-as $P sh -c 'cat > shared_prefs/app.xml'
# Datos de prueba propios (si existen): la base y sus fotos.
if [ -f "$SEMILLA/informes.db" ]; then
    for f in informes.db informes.db-wal informes.db-shm; do
        [ -f "$SEMILLA/$f" ] && a exec-in run-as $P sh -c "cat > databases/$f" < "$SEMILLA/$f"
    done
    a shell "run-as $P mkdir -p files/photos"
    for f in "$SEMILLA"/photos/*; do [ -f "$f" ] && a exec-in run-as $P sh -c "cat > files/photos/$(basename "$f")" < "$f"; done
    echo "datos de prueba: $SEMILLA" | tee -a "$OUT/resumen.txt"
fi
a shell settings put system accelerometer_rotation 1
# «No conservar actividades»: en Android 16 «settings put» no lo cambia (solo se ve el valor guardado); el estado real lo da
# dumpsys, que solo imprime mAlwaysFinishActivities cuando está activo. Se anota para saber en qué condición corrió el monkey.
dka() { a shell dumpsys activity | grep -q 'mAlwaysFinishActivities=true' && echo activo || echo apagado; }
echo "No conservar actividades: $(dka)" | tee -a "$OUT/resumen.txt"
a emu geo fix -74.0817 4.6097 2600 > /dev/null
# Que el monkey no baje la cortina: desde los ajustes rápidos activaba el modo avión y «No molestar» (etapa 3) y la ronda
# seguía en otra condición. Se bloquea la cortina mientras corre (cmd statusbar, viene con Android 12+; nada que bajar) y se
# devuelve al final; se comprueba en dumpsys (DISABLE_EXPAND = 0x10000). Por si acaso, tras cada tramo se miran y se apagan
# el modo avión y «No molestar», y queda anotado.
a shell cmd statusbar send-disable-flag statusbar-expansion > /dev/null 2>&1
dis=$(a shell dumpsys statusbar | grep -m1 'mDisabled1=' | tr -d '\r' | sed 's/.*=//')
if [ -n "$dis" ] && (( dis & 0x10000 )); then
    echo "Cortina: bloqueada durante el monkey" | tee -a "$OUT/resumen.txt"
else
    echo "OJO: este Android no deja bloquear la cortina; tras cada tramo se apagan el modo avión y «No molestar»." | tee -a "$OUT/resumen.txt"
fi
calm() {
    local air zen
    air=$(a shell settings get global airplane_mode_on | tr -d '\r'); zen=$(a shell settings get global zen_mode | tr -d '\r')
    [ "$air" = 1 ] && { echo "   el monkey activó el modo avión: se apaga" | tee -a "$OUT/resumen.txt"; a shell cmd connectivity airplane-mode disable > /dev/null 2>&1; }
    [ -n "$zen" ] && [ "$zen" != 0 ] && [ "$zen" != null ] && { echo "   el monkey activó «No molestar»: se apaga" | tee -a "$OUT/resumen.txt"; a shell cmd notification set_dnd off > /dev/null 2>&1; }
    return 0
}

sleep 8   # que Android termine de registrar la instalación (si no, cierra la tarea recién abierta)
for k in $(seq 1 "$ROUNDS"); do
    seed=$((SEED0 + k - 1))
    a logcat -c; a logcat -b crash -c
    echo "-- ronda $k, semilla $seed, $EVENTS eventos (tramos de 500: semillas $seed*100+1, +2…)" | tee -a "$OUT/resumen.txt"
    : > "$OUT/monkey-$seed.txt"
    # Por tramos: el monkey también toca la barra de navegación (Inicio, Recientes) y saca la app; cada tramo la vuelve a abrir.
    # --pct-syskeys 0: sin teclas Inicio/Atrás; --ignore-*: sigue tras un cierre para contarlos todos.
    for c in $(seq 1 $(( (EVENTS + 499) / 500 ))); do
        a shell am start -W -n $P/co.buildlog.app.MainActivity > /dev/null
        a shell monkey -p $P -s $((seed * 100 + c)) --pct-syskeys 0 --throttle 100 --ignore-crashes --ignore-timeouts \
            --ignore-security-exceptions --monitor-native-crashes -v 500 >> "$OUT/monkey-$seed.txt" 2>&1
        calm
    done
    a logcat -b crash -d > "$OUT/cierres-$seed.txt"
    a logcat -d > "$OUT/logcat-$seed.txt"
    a exec-out screencap -p > "$OUT/final-$seed.png"
    a shell am start -W -n $P/co.buildlog.app.MainActivity > /dev/null; sleep 3
    a shell dumpsys meminfo $P > "$OUT/memoria-$seed.txt" 2>&1
    n=$(grep -c 'FATAL EXCEPTION' "$OUT/cierres-$seed.txt")
    anr=$(grep -c 'NOT RESPONDING\|ANR in' "$OUT/monkey-$seed.txt" "$OUT/logcat-$seed.txt" | awk -F: '{s+=$2} END {print s}')
    pss=$(grep -E 'TOTAL PSS:' "$OUT/memoria-$seed.txt" | awk '{printf "%d MB", $3/1024}')
    echo "   cierres: $n · ANR: $anr · memoria al final: ${pss:-app cerrada} · eventos: $(grep -o 'Events injected: [0-9]*' "$OUT/monkey-$seed.txt" | awk '{s+=$3} END {print s+0}')" | tee -a "$OUT/resumen.txt"
    grep -h -A1 'FATAL EXCEPTION' "$OUT/cierres-$seed.txt" | grep -v 'FATAL\|^--' | sed 's/.*AndroidRuntime: //' | sort | uniq -c | sed 's/^/     /' | tee -a "$OUT/resumen.txt"
    grep -h 'Caused by' "$OUT/cierres-$seed.txt" | sed 's/.*AndroidRuntime: //' | sort | uniq -c | sed 's/^/     /' | tee -a "$OUT/resumen.txt"
done
a shell "run-as $P cat files/ultimo-error.txt" > "$OUT/ultimo-error.txt" 2>/dev/null

# Dejar el teléfono como estaba y apagarlo si lo arrancamos aquí.
a shell cmd statusbar send-disable-flag none > /dev/null 2>&1
a shell settings put global always_finish_activities 0
[ "$(dka)" = activo ] && echo "OJO: «No conservar actividades» sigue activo; apágalo en Opciones de desarrollador antes de apagar el emulador." | tee -a "$OUT/resumen.txt"
a emu power capacity 100 > /dev/null; a emu power status charging > /dev/null
[ "$OWN" = 1 ] && a emu kill > /dev/null
echo "Listo: $OUT"
