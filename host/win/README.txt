POCKETDROID FOR WINDOWS
(Bahasa Indonesia: lihat bagian kedua.)

Requires 64-bit Windows 10 (1803) or newer.

Getting started
1. Unpack the whole ZIP into one folder. Do not run it from inside the ZIP.
2. Start pocketdroid.exe. If Windows shows "Windows protected your PC", choose
   "More info", then "Run anyway": the program is not signed.
3. Drag an app into the window: .apk, .xapk, .apks, .apkm, or a .zip with
   APKs. Native libraries in it have to be for arm64-v8a.
F-Droid (https://f-droid.org) is a store for open-source apps that works here.
Google Play is not included.

Updating
Put the new program into this folder and start it. Apps and their data are
kept. The old program can be deleted then.

Controls
  Mouse, wheel         finger, scrolling
  Right button, Esc    Back
  F11                  full screen
  Ctrl+R               turn the device
  F10                  show the frame rate
  Ctrl+V               paste
Games get the arrow keys, WASD, Space and Enter.

For developers
  adb connect localhost:5555
Only this computer can connect. "pocketdroid.exe --no-adb" turns it off, and
"pocketdroid.exe --console" opens a shell without adb. A computer runs one
PocketDroid at a time.

Files
Everything is in the folder "storage" next to the program, or in
%LOCALAPPDATA%\PocketDroid if this folder cannot be written to. To uninstall,
delete the folder.

If something goes wrong
- The log is storage\pocketdroid.log. It can contain names of apps and addresses
  of web pages.
- Periksa.cmd tries all parts on this computer in about two minutes and writes
  storage\check.txt. That file contains no personal data.
- If a game has a wrong picture, let the processor draw OpenGL (in Settings).
- If an app stops by itself, try "pocketdroid.exe --no-jit" or
  "pocketdroid.exe --no-pack".

All options: pocketdroid.exe --help
More: https://github.com/zhinea/tinydroid
Licences: LICENSE.txt, NOTICE.txt and image\NOTICE.txt

Android is a trademark of Google LLC. PocketDroid is an independent project and
has no connection with Google.


------------------------------------------------------------------------------

POCKETDROID UNTUK WINDOWS

Memerlukan Windows 10 (1803) atau yang lebih baru, 64-bit.

Memulai
1. Ekstrak seluruh isi ZIP ke satu folder. Jangan dijalankan dari dalam ZIP.
2. Jalankan pocketdroid.exe. Kalau Windows menampilkan "Windows melindungi PC
   Anda", pilih "Info selengkapnya", lalu "Tetap jalankan": program ini tidak
   ditandatangani.
3. Seret aplikasi ke jendela: .apk, .xapk, .apks, .apkm, atau .zip berisi APK.
   Pustaka native di dalamnya harus untuk arm64-v8a.
F-Droid (https://f-droid.org) adalah toko aplikasi sumber terbuka yang bisa
dipakai di sini. Google Play tidak disertakan.

Memperbarui
Taruh program yang baru di folder ini, lalu jalankan. Aplikasi dan datanya
tetap ada. Setelah itu program yang lama boleh dihapus.

Kendali
  Tetikus, roda        jari, menggulir
  Tombol kanan, Esc    Kembali
  F11                  layar penuh
  Ctrl+R               memutar perangkat
  F10                  menampilkan laju gambar (FPS)
  Ctrl+V               menempel
Game menerima tombol panah, WASD, Spasi, dan Enter.

Untuk pengembang
  adb connect localhost:5555
Hanya komputer ini yang bisa tersambung. "pocketdroid.exe --no-adb"
mematikannya, dan "pocketdroid.exe --console" membuka shell tanpa adb. Satu
komputer hanya menjalankan satu PocketDroid.

Berkas
Semuanya ada di folder "storage" di sebelah program, atau di
%LOCALAPPDATA%\PocketDroid kalau folder ini tidak bisa ditulisi. Untuk mencopot
PocketDroid, hapus foldernya.

Kalau ada masalah
- Catatannya ada di storage\pocketdroid.log. Isinya bisa memuat nama aplikasi dan
  alamat halaman web.
- Periksa.cmd mencoba semua bagian di komputer ini dalam kira-kira dua menit
  dan menulis storage\check.txt. Tidak ada data pribadi di dalamnya.
- Kalau gambar game salah, biarkan prosesor yang menggambar OpenGL (di
  Setelan).
- Kalau aplikasi berhenti sendiri, coba "pocketdroid.exe --no-jit" atau
  "pocketdroid.exe --no-pack".

Semua opsi: pocketdroid.exe --help
Selengkapnya: https://github.com/zhinea/tinydroid
Lisensi: LICENSE.txt, NOTICE.txt, dan image\NOTICE.txt

Android adalah merek dagang Google LLC. PocketDroid adalah proyek independen dan
tidak berhubungan dengan Google.
