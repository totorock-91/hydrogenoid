#!/bin/bash
# Test de l'APK dans l'émulateur Android (CI) : installation, démarrage,
# absence de plantage, frappes aléatoires (monkey), journal et captures.
# Usage : android-smoke-test.sh <apk>   (résultats dans build/emulator/)
set -u
APK=$1
OUT=build/emulator
PKG=org.hydrogenoid.app
fail=0
mkdir -p "$OUT"

adb wait-for-device
adb install -r -g "$APK" || { echo "ÉCHEC : installation de l'APK impossible"; exit 1; }
adb logcat -c
# Réseau coupé : les frappes aléatoires ne doivent pas lancer de téléchargements de kits.
adb shell svc wifi disable || true
adb shell svc data disable || true

echo "== Démarrage"
adb shell am start -W -n "$PKG/.MainActivity" | tee "$OUT/demarrage.txt"
sleep 20
adb exec-out screencap -p > "$OUT/1-apres-demarrage.png"
if [ -z "$(adb shell pidof "$PKG" | tr -d '\r')" ]; then
  echo "ÉCHEC : l'appli ne tourne plus après le démarrage"
  fail=1
fi

echo "== Lecture par touche média : service de premier plan (lecture écran éteint)"
# La touche va à la fenêtre qui a le focus. Sur l'émulateur, une boîte « … isn't responding »
# du lanceur Google peut le prendre : on la referme et on ramène Hydrogenoid au premier plan.
focus_app() {
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    focus=$(adb shell dumpsys window | grep -m1 'mCurrentFocus' | tr -d '\r')
    case "$focus" in
      *"$PKG"*) return 0 ;;
      *"Not Responding"*|*"isn't responding"*) echo "fenêtre système au premier plan : $focus" ; adb shell input keyevent KEYCODE_BACK ;;
    esac
    adb shell am start -n "$PKG/.MainActivity" > /dev/null
    sleep 2
  done
  echo "ATTENTION : Hydrogenoid n'a pas le focus ($focus)"
  return 1
}
service_running() { adb shell dumpsys activity services "$PKG" | grep -q "PlaybackService"; }

started=0
for attempt in 1 2; do
  focus_app
  adb shell input keyevent KEYCODE_MEDIA_PLAY_PAUSE
  sleep 5
  if service_running; then started=1; break; fi
  echo "touche média sans effet (essai $attempt)"
done
adb exec-out screencap -p > "$OUT/1b-lecture.png"
if [ "$started" = 1 ]; then
  echo "service de lecture actif pendant la lecture : OK"
else
  echo "ÉCHEC : le service de lecture ne tourne pas pendant la lecture"
  fail=1
fi
focus_app
adb shell input keyevent KEYCODE_MEDIA_PLAY_PAUSE
sleep 3
if service_running; then
  echo "ÉCHEC : le service de lecture tourne encore après l'arrêt"
  fail=1
else
  echo "service de lecture arrêté avec la lecture : OK"
fi

# Frappes aléatoires en 4 séries de 500 : l'appli est ramenée au premier plan avant
# chaque série (un geste peut l'envoyer en arrière-plan). Le monkey ignore les
# plantages des autres applis de l'émulateur (lanceur Google…) : seuls ceux de
# Hydrogenoid comptent, d'après le journal système.
for serie in 1 2 3 4; do
  echo "== Frappes aléatoires, série $serie/4"
  adb shell am start -n "$PKG/.MainActivity" > /dev/null
  sleep 2
  adb shell monkey -p "$PKG" --ignore-crashes --ignore-timeouts --ignore-security-exceptions --ignore-native-crashes \
    --pct-syskeys 0 --pct-appswitch 0 --pct-nav 0 --pct-majornav 0 \
    --throttle 100 -s $((41 + serie)) -v 500 >> "$OUT/monkey.txt" 2>&1
  sleep 2
  adb exec-out screencap -p > "$OUT/$((serie + 1))-apres-serie-$serie.png"
done

adb logcat -d > "$OUT/logcat-complet.txt"
adb logcat -d -s Hydrogenoid:V h2engine:V AndroidRuntime:E DEBUG:V > "$OUT/logcat-hydrogenoid.txt"

# Plantage Java/Kotlin de notre processus (les autres applis sont ignorées).
if grep -A2 "FATAL EXCEPTION" "$OUT/logcat-complet.txt" | grep -q "Process: $PKG"; then
  echo "ÉCHEC : plantage Java/Kotlin de Hydrogenoid"
  grep -B2 -A40 "Process: $PKG" "$OUT/logcat-complet.txt" | head -80
  fail=1
fi
# Plantage natif (moteur C++) : rapport « tombstone » du système pour notre paquet.
if grep -q ">>> $PKG <<<" "$OUT/logcat-complet.txt"; then
  echo "ÉCHEC : plantage natif"
  grep -B5 -A40 ">>> $PKG <<<" "$OUT/logcat-complet.txt" | head -80
  fail=1
fi
if grep -q "// CRASH: $PKG" "$OUT/monkey.txt"; then
  echo "ÉCHEC : plantage pendant les frappes aléatoires"
  grep -A20 "// CRASH: $PKG" "$OUT/monkey.txt" | head -40
  fail=1
fi
if grep -q -E "ANR in $PKG|NOT RESPONDING: $PKG" "$OUT/logcat-complet.txt" "$OUT/monkey.txt"; then
  echo "ATTENTION : Hydrogenoid a cessé de répondre (ANR) pendant les frappes aléatoires"
  grep -A10 "ANR in $PKG" "$OUT/logcat-complet.txt" | head -20
fi
autres=$(grep -A2 "FATAL EXCEPTION" "$OUT/logcat-complet.txt" | grep -o "Process: [a-z0-9_.]*" | grep -v "$PKG" | sort -u | tr '\n' ' ')
[ -n "$autres" ] && echo "(plantages d'autres applis de l'émulateur, sans rapport : $autres)"
echo "Frappes injectées : $(grep -o 'Events injected: [0-9]*' "$OUT/monkey.txt" | awk '{s+=$3} END {print s}')"

echo "== Journal de l'appli (extrait)"
grep -E "Démarrage|Moteur natif|Sortie|Kits disponibles|Chanson|Échantillons|ERREUR|ATTENTION|crash" "$OUT/logcat-hydrogenoid.txt" | head -40
echo "== Résultat : $([ $fail = 0 ] && echo OK || echo ÉCHEC)"
exit $fail
