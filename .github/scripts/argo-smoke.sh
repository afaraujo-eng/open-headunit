#!/usr/bin/env bash
# CarPlay Argo no Android antigo: instala ao lado do app Android Auto, abre 3 vezes a frio,
# toca na tela ao acaso e falha se houver qualquer erro fatal ou API ausente.
set -u
PKG=deezer.android.app
OUT=smoke; mkdir -p "$OUT"; status=0
FAULTS="FATAL EXCEPTION|NoSuchMethodError|NoClassDefFoundError|NoSuchFieldError|VerifyError|UnsatisfiedLinkError|ClassNotFoundException|ANR in $PKG"
api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
echo "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $api), tela: $(adb shell dumpsys window | grep -m1 -oE 'init=[0-9x]+' )"
fail() { echo "::error::API $api: $1"; status=1; }

if [ -f outro/AndroidAuto-Argo.apk ]; then
  adb install -r outro/AndroidAuto-Argo.apk 2>&1 | tee "$OUT/outro.txt" | tail -1
fi
adb install -r apk/CarPlay-Argo-x86.apk > "$OUT/install.txt" 2>&1; tail -1 "$OUT/install.txt"
grep -q Success "$OUT/install.txt" || { fail "instalação falhou"; exit 1; }
adb shell pm list packages | grep -E "deezer|spotify"

for n in 1 2 3; do
  adb shell am force-stop $PKG; adb logcat -c
  timeout 90 adb shell am start -W -n $PKG/com.andrerinas.openheadunit.main.MainActivity > "$OUT/start$n.txt" 2>&1
  sleep 20
  adb logcat -d -v threadtime > "$OUT/logcat$n.txt"
  adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png "$OUT/tela$n.png" >/dev/null 2>&1
  adb shell ps | grep -q $PKG && echo "abertura $n: ok" || fail "abertura $n: o app não ficou aberto"
  adb shell dumpsys window windows | grep -m1 mCurrentFocus
done

adb logcat -c
adb shell monkey -p $PKG --throttle 200 --pct-syskeys 0 -s 42 -v 1500 > "$OUT/monkey.txt" 2>&1
tail -3 "$OUT/monkey.txt"
adb logcat -d -v threadtime > "$OUT/logcat-monkey.txt"
grep -q "// CRASH: $PKG\|NOT RESPONDING: $PKG" "$OUT/monkey.txt" && fail "toques ao acaso derrubaram o app"
grep -nE "$FAULTS" "$OUT"/logcat*.txt > "$OUT/faults.txt" && { fail "erro fatal ou API ausente"; head -60 "$OUT/faults.txt"; grep -A25 -m2 "FATAL EXCEPTION" "$OUT"/logcat*.txt | cut -c1-240; }

adb shell run-as $PKG cat /data/data/$PKG/shared_prefs/settings.xml > "$OUT/prefs.xml" 2>/dev/null
echo "--- padrões gravados"; grep -E "platform|connection-modes|carplay" "$OUT/prefs.xml"
adb shell dumpsys package $PKG | grep -iE "usb_device|USB_DEVICE_ATTACHED" | head -4
exit $status
