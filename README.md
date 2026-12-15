# FLOVI — Floating Video

FLOVI adalah proyek aplikasi Android untuk membuat, menyimpan, dan
menampilkan karakter animasi sebagai floating overlay.

## Project Status

Internal development — Diagnostic APK milestone.

## Repository

https://github.com/nopal0871/FLOVI

## Development

- Android Native
- Kotlin
- GitHub Actions
- On-device media processing

## Diagnostic APK

Diagnostic APK digunakan untuk menguji:
- Android MediaCodec capabilities.
- Video decoder dan encoder.
- Graphics information.
- Overlay permission.
- Edit Mode dan Pass-through Mode.

Build dilakukan melalui GitHub Actions.

## Documentation

Lihat [FLOVI_PROJECT.md](FLOVI_PROJECT.md) untuk arah proyek,
keputusan teknis, dan tahapan pengembangan.

## Privacy

Pemrosesan media FLOVI direncanakan berlangsung lokal di perangkat.
Diagnostic APK tidak mengunggah video pengguna.
