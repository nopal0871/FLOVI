# FLOVI PROJECT

## 1. Identitas

Nama: FLOVI
Kepanjangan: Floating Video
Platform: Android Native
Repository: https://github.com/nopal0871/FLOVI

FLOVI adalah aplikasi untuk membuat, menyimpan, dan menampilkan karakter
animasi sebagai floating overlay di atas aplikasi lain.

## 2. Tujuan

Pengguna dapat mengubah potongan video menjadi karakter animasi tanpa audio,
menyimpannya secara lokal, lalu menampilkan karakter tersebut di atas aplikasi lain.

Semua pemrosesan dilakukan secara lokal di perangkat.
Tidak ada kewajiban mengunggah video ke server.

## 3. Alur Utama

1. Impor video.
2. Pilih segmen video maksimal 5 detik.
3. Tentukan background mode.
4. Pilih FPS: 24 atau 30.
5. Proses video di perangkat.
6. Tampilkan preview hasil.
7. Pengguna dapat menyimpan, menyesuaikan pengaturan, memproses ulang,
   atau membatalkan.
8. Hasil yang disimpan masuk ke Character Library.
9. Pengguna memilih maksimal 3 karakter untuk ditampilkan bersamaan.

## 4. Background Mode

### Original
Mempertahankan background asli video.

### Transparent
Menghasilkan video dengan transparansi.

Metode V1:
- Green Screen
- Black Screen

Auto Removal:
- Coming Soon.
- Tidak boleh ditampilkan sebagai fitur aktif V1.

### Solid Background
Pengguna memilih warna solid melalui color picker.

Detail teknis pemisahan foreground dan penggantian background
harus dipastikan sebelum implementasi.

Tidak termasuk V1:
- Gradient background.
- Image background.

## 5. Format Media

- Video menjadi format animasi utama, bukan GIF.
- Kandidat format transparan: WebM VP9 + Alpha.
- Kompatibilitas decoder Android wajib diuji sebelum format dikunci.
- Alternatif rendering harus disiapkan jika decoder perangkat tidak mendukung alpha.
- Tidak ada audio.
- Animasi diputar berulang (loop).
- FPS pilihan: 24 dan 30.

## 6. Character Library

- Penyimpanan lokal.
- Jumlah karakter tersimpan tidak dibatasi aplikasi secara artifisial.
- Batas karakter aktif bersamaan: 3.
- Batas penyimpanan mengikuti kapasitas perangkat.
- Metadata dan file media dikelola terpisah.

## 7. Floating Overlay

Rencana implementasi:
- Android WindowManager.
- TYPE_APPLICATION_OVERLAY.
- Meminta izin overlay dari pengguna.
- Setiap karakter dapat dipindahkan dan diubah ukurannya.
- Pengguna dapat mengganti, menyembunyikan, menampilkan, atau menghapus karakter.
- Posisi terakhir sebisa mungkin dipulihkan.

Perlu diperhatikan:
- Penggunaan RAM dan baterai.
- Batas decoder video aktif.
- Pembersihan resource ketika karakter dihentikan.
- Kompatibilitas Android versi baru.
- Perilaku sentuhan agar tidak mengganggu aplikasi di belakang overlay.

## 8. Arsitektur yang Direncanakan

Creation Engine:
- Import dan trim video.
- Decode dan proses background.
- Chroma key.
- Encoding output.
- Preview.
- Penyimpanan hasil.

Floating Engine:
- Memutar file hasil pemrosesan.
- Mengelola maksimal 3 overlay.
- Mengatur posisi, ukuran, visibilitas, dan lifecycle playback.

Creation Engine dan Floating Engine harus dipisahkan.

Floating Engine tidak boleh mengulang proses background removal.
Ia hanya memutar hasil yang sudah diproses.

## 9. Kandidat Teknologi

Belum final, wajib audit terlebih dahulu:
- Kotlin.
- Jetpack Compose.
- Android WindowManager.
- MediaCodec / Media3.
- GPU shader / OpenGL ES untuk chroma key.
- Room untuk metadata.
- Penyimpanan privat aplikasi.
- WebM VP9 + Alpha sebagai kandidat format transparan.

Auto Removal berbasis model lokal seperti LiteRT atau ONNX Runtime
hanya dipertimbangkan untuk pengembangan berikutnya.

## 10. Build dan Development

- Pengembangan Android Native.
- Source code dikelola melalui GitHub.
- Build APK menggunakan GitHub Actions.
- Termux digunakan untuk Git dan pengelolaan source.
- Hindari instalasi Android SDK dan proses build berat di Termux.
- Setiap tahap harus diperiksa dan diuji sebelum melanjutkan.
- Audit sebelum perubahan source code.
- Jangan mengubah keputusan desain tanpa persetujuan pengguna.

## 11. Keamanan

Jangan pernah memasukkan:
- Keystore signing.
- Password.
- Access token.
- API secret.
- Data pribadi.

ke repository publik.

## 12. Keputusan yang Belum Final

- Package name.
- Minimum Android SDK.
- Versi Gradle dan Kotlin.
- Versi Android Gradle Plugin.
- Format output final setelah uji decoder.
- Metode teknis Solid Background.
- Detail kontrol sentuhan overlay.
- Arsitektur service dan lifecycle overlay.

## 13. Urutan Pengembangan

1. Inisialisasi repository.
2. Audit kebutuhan Android dan kompatibilitas media.
3. Tentukan arsitektur dan dependency.
4. Buat struktur project Android.
5. Buat GitHub Actions untuk build APK.
6. Pastikan initial build berhasil.
7. Implementasi Creation Engine.
8. Implementasi preview dan Character Library.
9. Implementasi Floating Engine.
10. Optimasi performa dan pengujian perangkat.

## 14. Instruksi untuk AI Berikutnya

Sebelum mengubah source code:
1. Baca dokumen ini.
2. Periksa kondisi repository dan Git status.
3. Periksa file yang sudah ada.
4. Jangan mengasumsikan fitur sudah diimplementasikan hanya karena tertulis di dokumen.
5. Audit kompatibilitas dan dependency sebelum menetapkan versi.
6. Jangan mengubah keputusan yang sudah disepakati tanpa persetujuan.
7. Perbarui dokumen ini setelah keputusan atau implementasi penting.
8. Jika konteks percakapan mulai mendekati batas, perbarui dokumen ini
   agar pekerjaan dapat dilanjutkan oleh AI lain.


## 15. Keputusan Kontrol Overlay

Fitur kontrol V1 yang disetujui:
- Edit Mode: karakter dapat dipindahkan dan diubah ukurannya.
- Pass-through Mode: karakter tidak menerima sentuhan sehingga pengguna
  dapat berinteraksi dengan aplikasi di belakangnya.

Catatan implementasi:
- Menggunakan WindowManager dan TYPE_APPLICATION_OVERLAY.
- Android 12+ memiliki pembatasan keamanan untuk touch-through overlay.
- Maximum obscuring opacity dan perilaku beberapa overlay harus diuji.
- Kandidat desain: satu jendela overlay yang mengelola maksimal tiga karakter.
- Implementasi final menunggu pengujian pada Android 16 / HyperOS.

## 16. Hasil Audit Perangkat Awal

Perangkat pengujian:
- Manufacturer: Xiaomi
- Model: 24040RN64Y
- Android: 16
- API Level: 36
- ABI: arm64-v8a
- CPU cores terdeteksi: 2
- RAM total: sekitar 7.5 GB
- RAM available saat pemeriksaan: sekitar 2.57 GB
- OpenGL ES: 3.2
- EGL property: meow
- Vulkan property: Mali
- Storage kosong saat pemeriksaan: sekitar 2.5 GB

Catatan:
- Daftar decoder belum berhasil diperoleh melalui Termux.
- Dukungan VP9 Alpha belum terbukti.
- Dukungan RGBA graphics tidak membuktikan decoder menghasilkan alpha.
- Perlu aplikasi diagnostik Android berbasis MediaCodecList.
- Perlu uji rendering transparan dan performa 1, 2, dan 3 karakter.


## 17. Diagnostic APK Milestone

Tujuan:
Membuat aplikasi internal untuk menguji kemampuan perangkat Android
sebelum implementasi FLOVI utama.

Riwayat package:
- Package diagnostic awal: com.nopal.flovi.diagnostic
- Package aplikasi FLOVI saat ini: com.flovi.cola
- Debug applicationId: com.flovi.cola.debug
- Release applicationId: com.flovi.cola

Package diagnostic lama telah digantikan oleh konfigurasi FLOVI
saat ini. Debug dan Release dapat dipasang berdampingan.

Release menggunakan permanent keystore melalui GitHub Actions Secrets.
Keystore dan password tidak boleh disimpan di repository.

Konfigurasi awal:
- Android Gradle Plugin: 8.13.2
- Gradle: 8.13
- Kotlin: 2.2.21
- JDK: 17
- Compile SDK: 36
- Target SDK: 36
- Minimum SDK: 26

Fitur Diagnostic APK:
- Membaca MediaCodecList.
- Menampilkan decoder dan encoder video.
- Menampilkan hardware/software codec.
- Menampilkan MIME type.
- Menampilkan rentang resolusi dan FPS.
- Menampilkan color formats dan profile levels.
- Membaca informasi perangkat dan OpenGL ES.
- Meminta izin overlay.
- Menampilkan overlay pengujian.
- Menguji Edit Mode dan Pass-through Mode.

Batasan:
- Daftar codec bukan bukti dukungan VP9 Alpha.
- Belum menguji encoding video transparan.
- Belum menguji playback video transparan.
- Belum menguji tiga decoder bersamaan.
- Overlay pengujian belum menggunakan foreground service.
- Diagnostic APK bukan aplikasi FLOVI final.

Build:
- GitHub Actions.
- Workflow: .github/workflows/android.yml
- Artifact: FLOVI-Diagnostic-APK
- Output: app-debug.apk

Tahap setelah APK berhasil dibuat:
1. Instal di perangkat pengujian.
2. Ambil laporan codec.
3. Uji overlay Edit Mode.
4. Uji Pass-through Mode dengan aplikasi lain di belakangnya.
5. Rancang pengujian video transparan.
6. Catat hasil sebelum menentukan media engine final.

## 18. Hasil Pengujian Overlay — Redmi 13

Perangkat:
- Xiaomi 24040RN64Y
- Android 16 / API 36
- HyperOS

Hasil pengujian manual:
- Overlay permission: PASS.
- Menampilkan test overlay: PASS.
- Drag overlay dalam Edit Mode: PASS.
- Sentuhan tidak menembus overlay dalam Edit Mode: PASS.
- Scroll aplikasi di belakang overlay dalam Pass-through Mode: PASS.
- Tap aplikasi di belakang overlay dalam Pass-through Mode: PASS.

Kesimpulan:
- Implementasi dasar WindowManager dan FLAG_NOT_TOUCHABLE
  berhasil pada perangkat pengujian ini.
- Belum membuktikan stabilitas tiga karakter bersamaan.
- Belum membuktikan kompatibilitas seluruh perangkat Android.

Temuan codec:
- VP9 decoder yang terdaftar: software decoder.
- VP8 encoder yang terdaftar: software encoder.
- AV1 decoder yang terdaftar: software decoder.
- Daftar codec belum membuktikan dukungan alpha transparency.
- Format output final belum ditetapkan.

## 19. Alpha Rendering Diagnostic

Tujuan:
Menguji jalur rendering OpenGL ES dengan alpha channel di atas aplikasi lain.

Metode:
- GLSurfaceView.
- EGL config RGBA 8:8:8:8.
- Surface format PixelFormat.TRANSLUCENT.
- OpenGL ES 2.0 shader.
- Animasi ring dengan alpha transparan.
- Overlay menggunakan TYPE_APPLICATION_OVERLAY.

Kriteria pengujian:
1. Ring terlihat.
2. Area di luar ring transparan.
3. Bagian tengah ring transparan.
4. Aplikasi di belakang terlihat melalui area transparan.
5. Animasi berjalan ketika aplikasi lain berada di depan.

Batasan:
- Tes ini hanya menguji GPU rendering dan window compositing.
- Tes ini bukan bukti video decoder dapat menghasilkan alpha.
- Tes video alpha harus dilakukan terpisah setelah tes ini.
