mkdir -p out; P=com.tpj.catdog; A="adb shell am start -W -S -n $P/.SmokeActivity"
s(){ adb exec-out screencap -p > out/$1.png; }
adb root; sleep 3; adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk > out/log.txt 2>&1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS; adb logcat -c
$A >> out/log.txt 2>&1; sleep 6; s 1
adb shell input tap 220 500; sleep 0.5; s 2; sleep 0.4; s 3; sleep 7; s 4
adb shell dumpsys vibrator_manager | grep -iE "catdog" | tail -5 >> out/log.txt
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -o 'content-desc="Szívet[^/]*bounds="[^"]*"' >> out/log.txt
$A --es pet dog >> out/log.txt; sleep 2; adb shell input tap 220 500; sleep 0.6; s 5
$A --es pet cat --ez love true >> out/log.txt; sleep 2; s 6
adb shell cmd statusbar expand-notifications; sleep 2; s 7; adb shell cmd statusbar collapse
adb shell pm clear $P; adb shell am start -W -n $P/.MainActivity >> out/log.txt 2>&1; sleep 15; s 8
adb logcat -d | grep -E "AndroidRuntime|FATAL|catdog|chromium|RemoteViews" | tail -80 >> out/log.txt
true
