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

foto() { adb shell screencap -p /data/local/tmp/s.png; adb pull /data/local/tmp/s.png "$OUT/$1.png" >/dev/null 2>&1; }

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
  foto "tela$n"
  adb shell ps | grep -q $PKG && echo "abertura $n: ok" || fail "abertura $n: o app não ficou aberto"
  adb shell dumpsys window windows | grep -m1 mCurrentFocus
done

echo "--- sessão CarPlay com adaptador simulado"
adb push app/src/fakebox/video/teste.h264 /data/local/tmp/teste.h264 >/dev/null 2>&1
adb shell chmod 644 /data/local/tmp/teste.h264
adb logcat -c
adb shell am broadcast -n $PKG/com.andrerinas.openheadunit.fakebox.FakeBoxReceiver >/dev/null
sleep 25
foto carplay1; sleep 1; foto carplay2
adb shell dumpsys window windows | grep -m1 mCurrentFocus | grep -q CarPlayBoxActivity && echo "tela do CarPlay: aberta" || fail "a tela do CarPlay não ficou aberta"
PID=$(adb shell ps | grep $PKG | head -1 | awk '{print $2}')
adb shell "kill -3 $PID"; sleep 3; adb shell cat /data/anr/traces.txt > "$OUT/traces.txt"
echo "--- linha principal"; sed -n '/^"main"/,/^$/p' "$OUT/traces.txt" | grep -E '^"main"|  at |waiting|native:' | head -45
echo "--- registro da abertura"; adb logcat -d -v time | grep -E "raising|CarPlayBoxActivity|SurfaceBlack|holder|ActivityManager.*(START|Displayed|ANR)|AndroidRuntime|Caused by" | grep -v 'D/AndroidRuntime' | cut -c1-190 | head -40
adb shell input tap 200 300; sleep 3; adb shell input tap 800 150; sleep 2
adb shell input swipe 200 500 800 500; sleep 2
adb shell am broadcast -a com.roadrover.frontpane.keyevent.media --es action next >/dev/null; sleep 1
adb shell am broadcast -a com.roadrover.frontpane.keyevent.media --es action next_saved >/dev/null; sleep 1
adb logcat -d -v threadtime > "$OUT/logcat-carplay.txt"
grep -E "FakeBox|CarPlayBox:|SurfaceBlackFlush|Roadrover media" "$OUT/logcat-carplay.txt" | cut -c1-170 | head -60
[ "$(grep -c 'FakeBox.*touch action' "$OUT/logcat-carplay.txt")" -ge 6 ] || fail "toques não chegaram ao adaptador"
echo "--- decodificador"; grep -vE "FakeBox|CarPlayBox:|dalvikvm|AudioTrack" "$OUT/logcat-carplay.txt" | grep -iE "VideoDecoder|codec|OMX|decoder|stage|ACodec|render|gralloc|SurfaceTexture|SurfaceFlinger|dropp|stall" | cut -c1-230 | awk '!v[substr($0,45,90)]++' | head -70
python3 - "$OUT" <<'P' || fail "o vídeo não apareceu ou está parado"
import sys
from PIL import Image
o=sys.argv[1]; a=Image.open(o+'/carplay1.png').convert('RGB'); b=Image.open(o+'/carplay2.png').convert('RGB')
print('tela',a.size); w,h=a.size
if h>w: a=a.rotate(90,expand=True); b=b.rotate(90,expand=True); w,h=a.size
l=a.getpixel((w//4,h//8)); r=a.getpixel((w*3//4,h//8)); print('esquerda',l,'direita',r)
mov=sum(x!=y for x,y in zip(a.getdata(),b.getdata())); print('pixels que mudaram',mov)
ok=l[1]>120 and l[1]>l[2]+40 and r[2]>120 and r[2]>r[1]+40 and mov>2000
sys.exit(0 if ok else 1)
P
adb shell input keyevent 4; sleep 4
adb shell ps | grep -q $PKG || fail "o app caiu ao sair do CarPlay"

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
