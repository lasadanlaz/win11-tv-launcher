# Win11 TV Launcher

Launcher Android TV bergaya Windows 11, dibuat dengan Kotlin + ViewBinding.

## Fitur

- Tampilan desktop ala Windows 11 (background gradient, taskbar tengah, Start menu overlay)
- Start menu dengan pinned apps, recommended, user, dan power/options
- Taskbar dengan tombol Start, search, pinned app cepat, tombol All Apps, settings, jam & tanggal
- Flyout volume portrait di atas ikon speaker: bisa digeser (sentuh/remote), mute, gaya Start menu
- Cuaca realtime dari Open-Meteo (suhu, mendung/awan, kelembapan, angin) + fallback BMKG, refresh tiap 10 menit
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
5. Unduh artifact `win11-tv-launcher-debug`.

## Signing tetap (update tanpa hapus data)

Workflow build memakai keystore tetap dari GitHub Secrets:

- `KEYSTORE_BASE64` - isi keystore (.jks) yang di-encode base64
- `KEYSTORE_PASSWORD` - password keystore
- `KEY_ALIAS` - alias key
- `KEY_PASSWORD` - password key

Selama keystore sama dipakai, APK versi baru bisa dipasang dengan
`adb install -r` tanpa uninstall dan tanpa kehilangan data launcher.
