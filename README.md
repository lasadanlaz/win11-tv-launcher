# Win11 TV Launcher

Launcher Android TV bergaya Windows 11, dibuat dengan Kotlin + ViewBinding.

## Fitur

- Tampilan desktop ala Windows 11 (background gradient, taskbar tengah, Start menu overlay)
- Start menu dengan pinned apps, recommended, user, dan power/options
- Taskbar dengan tombol Start, search, pinned app cepat, tombol All Apps, settings, jam & tanggal
- Daftar semua aplikasi (All Apps) dengan pencarian
- Navigasi ramah remote/DPAD Android TV (focus scale/selector)
- Mendukung intent `HOME`, `LEANBACK_LAUNCHER`, dan `LAUNCHER`

## Struktur utama

- `app/src/main/java/com/win11tv/launcher/` - kode launcher
- `app/src/main/res/layout/` - layout UI
- `.github/workflows/build.yml` - workflow GitHub Actions untuk build APK

## Build lokal

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/`

## Build lewat GitHub Actions

1. Push project ini ke repository GitHub.
2. Buka tab **Actions**.
3. Pilih workflow **Build Android APK**.
4. Jalankan lewat **Run workflow** (atau otomatis saat push ke `main/master`).
5. Unduh artifact `win11-tv-launcher-debug` dan `win11-tv-overlay-debug`.

## Overlay dim TV Settings

Modul `overlay/` adalah RRO kecil untuk aplikasi Settings bawaan
(`com.android.tv.settings`). Overlay ini menurunkan `backgroundDimAmount` tema
`Theme.Settings.Transparent` dari `0.8` menjadi `0.35`, sehingga launcher
(wallpaper + taskbar) di belakang panel Settings tidak terlalu gelap.

```bash
adb install -r overlay-debug.apk
adb shell cmd overlay enable com.win11tv.overlay.tvsettings
adb shell am force-stop com.android.tv.settings
```

Catatan:

- Overlay harus ditandatangani dengan sertifikat platform. Perangkat ini
  memakai test key AOSP standar, jadi `overlay/platform.p12` (test key publik
  AOSP) dipakai sebagai signing config.
- `overlay/stub.apk` hanya dipakai saat link agar resource privat
  `Theme.Settings`/`SettingsWindowAnimationStyle` bisa direferensikan.
- Overlay tetap aktif setelah reboot. Jika overlay di-uninstall lalu dipasang
  ulang, jalankan lagi `cmd overlay enable ...`.
