# JVM harness

Tiga kelas Java biasa (tanpa Android) untuk menjalankan engine simulasi langsung
di komputer.

- `EngineTest`  — tabel kalibrasi: HRmax / HR istirahat / VO2max / zona untuk
  enam kelompok umur x lima level kebugaran, faktor Minetti per gradien, delapan
  skenario lengkap, uji determinisme, dan jejak per 60 detik pada rute berbukit.
  Jalankan ini setiap kali Anda mengubah rumus di `Physiology` untuk melihat
  apakah angkanya masih masuk akal.
- `ExportTest` — membangkitkan satu aktivitas lalu menulis
  `/tmp/out.gpx`, `/tmp/out.tcx`, `/tmp/out.json`, dan memeriksa bahwa stream
  JSON identik antar dua run dengan seed yang sama.
- `BleHrTest` — memeriksa paket Heart Rate Measurement (0x2A37) terhadap
  spesifikasi Bluetooth SIG: bit flag, format uint8, RR-Interval dalam satuan
  1/1024 detik, dan urutan byte little-endian. Salah satu byte saja membuat
  aplikasi penerima menolak paket tanpa pesan kesalahan, jadi bagian ini
  memang layak diuji terpisah.

```bash
cd ..                     # ke akar proyek
javac -d /tmp/simclasses \
  $(find app/src/main/java/com/alimoto/simtracklab/model \
        app/src/main/java/com/alimoto/simtracklab/engine \
        app/src/main/java/com/alimoto/simtracklab/export -name '*.java') \
  app/src/main/java/com/alimoto/simtracklab/ble/HeartRateMeasurement.java \
  tools/jvm-harness/*.java
java -cp /tmp/simclasses EngineTest
java -cp /tmp/simclasses ExportTest
java -cp /tmp/simclasses BleHrTest
```

Untuk membangkitkan dataset besar, salin `ExportTest` dan lakukan perulangan
atas kombinasi `AthleteProfile` x `EffortPreset` x seed, lalu tulis tiap hasil
ke berkas terpisah.
