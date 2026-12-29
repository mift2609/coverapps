# CoverApps

Launcher overlay ringan untuk layar cover Z Flip3 (display 1, 512x260).
Menampilkan grid semua app + tombol `☰` (kembali ke daftar app) dan `←` (back)
di layar cover. App dibuka di display 1 via root (`su -c am start --display 1`).

## Build
Push ke GitHub -> Actions `build` -> artifact `CoverApps.apk`.

## Install di zflip
```
adb install -r CoverApps.apk
adb shell su -c 'appops set com.qiiin.coverapps SYSTEM_ALERT_WINDOW allow'
adb shell su -c 'magisk --sqlite "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($(adb shell su -c \"stat -c %u /data/data/com.qiiin.coverapps\"),2,0,1,1)"'
adb shell su -c 'am start-foreground-service -n com.qiiin.coverapps/.LauncherService'
```
