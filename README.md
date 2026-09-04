# SimTrack Lab

Aplikasi Android (Java) untuk **membangkitkan aktivitas olahraga sintetis yang
masuk akal secara fisiologis** — pilih jalur di peta, atur profil atlet dan pola
usaha, lalu aplikasi menghasilkan jejak GPS + detak jantung + cadence + power +
kalori per detik, mengekspornya ke GPX/TCX/JSON, dan mengirimkannya ke backend
Anda sendiri.

Dipakai untuk: mengembangkan dan menguji aplikasi pelacak aktivitas buatan
sendiri tanpa harus benar-benar lari 20 km tiap kali menguji, dan untuk memberi
makan pipeline deteksi di sisi server dengan data yang bentuknya terkendali.

---

## Tiga jalur keluar

Hasil simulasi bisa keluar lewat tiga jalur, dan ketiganya punya sifat yang
sangat berbeda. Pilih sesuai yang mau Anda uji.

### 1. Berkas & HTTP — menguji backend

GPX / TCX / JSON, atau POST langsung ke endpoint Anda. Tidak menyentuh apa pun
di luar aplikasi ini. Ini jalur untuk menguji parser, aturan validasi, logika
deteksi, dan dashboard di server.

### 2. Lokasi tiruan tingkat sistem — menguji aplikasi Android Anda

Tab **Sistem** → "Aktifkan lokasi tiruan". Memakai API resmi Android
(`LocationManager.addTestProvider` / `setTestProviderLocation`) yang memang
disediakan platform supaya pengembang bisa menguji aplikasi berbasis lokasi
tanpa berpindah tempat. Posisi disuntikkan ke provider `gps`, `network`, dan
`fused` (API 31+), jadi aplikasi yang memakai `LocationManager` maupun
`FusedLocationProviderClient` sama-sama menerimanya.

Syarat di perangkat:

1. Opsi pengembang aktif
2. Opsi pengembang → **"Pilih aplikasi lokasi tiruan"** → SimTrack Lab
3. Izin lokasi presisi diberikan ke aplikasi ini

Tombol "Cek kesiapan" di tab Sistem memeriksa ketiganya dan menyebutkan mana
yang kurang.

> **Yang harus disadari:** selama menyala, posisi ini terbaca oleh **semua**
> aplikasi di HP, bukan hanya aplikasi Anda. Itu sifat fiturnya, bukan pilihan
> desain aplikasi ini. Gunakan untuk menguji aplikasi Anda sendiri. Memakainya
> terhadap layanan pihak ketiga — papan peringkat, telematik asuransi, absensi
> berbasis geofence — melanggar ketentuan layanan mereka dan pada banyak kasus
> masuk kategori penipuan. Matikan lagi setelah selesai menguji; aplikasi juga
> melepas provider otomatis saat simulasi berhenti dan saat aplikasi ditutup.

Saat lokasi tiruan aktif, percepatan pemutaran dikunci ke 1x. Memancarkan
posisi yang melompat puluhan meter per detik hanya menghasilkan kecepatan
mustahil di aplikasi penerima.

### 3. BLE Heart Rate — menguji jalur sensor

Tab **Sistem** → "Siarkan BPM lewat BLE". HP menjadi peripheral Bluetooth LE
yang mengimplementasikan **Heart Rate Service** resmi Bluetooth SIG
(UUID `0x180D`). Bagi aplikasi kebugaran mana pun, perangkat ini tampak persis
seperti chest strap: dipindai, dipasangkan, lalu berlangganan notifikasi
Heart Rate Measurement seperti biasa. Paketnya membawa RR-Interval juga,
sehingga aplikasi yang menghitung HRV tetap dapat data.

Dua batasan yang nyata dan tidak bisa dihindari:

- Stack Bluetooth Android umumnya **tidak** memantulkan siaran ke dirinya
  sendiri. Aplikasi di HP yang sama biasanya tidak akan menemukan peripheral
  ini. Jalankan SimTrack Lab di satu HP, aplikasi yang diuji di HP kedua.
- Sebagian chipset tidak mendukung mode peripheral sama sekali. Kalau
  `isMultipleAdvertisementSupported()` bernilai false, perangkat itu memang
  tidak bisa, dan aplikasi akan mengatakannya.

### Yang tidak ada di sini, dan alasannya

Menyuntik nilai detak jantung ke **aplikasi lain di HP yang sama** tidak punya
API resmi di Android. Satu-satunya cara adalah root plus hooking framework
(Xposed/LSPosed, Frida) untuk menambal `SensorManager` atau stack BLE di dalam
proses aplikasi target. Itu tidak disertakan: tujuannya semata-mata menembus
integritas aplikasi lain, sedangkan kebutuhan pengujian yang sah sudah
tercakup jalur BLE di atas — yang justru lebih realistis karena melewati jalur
kode yang sama dengan strap sungguhan.

### Penandaan

Setiap keluaran berkas dan HTTP membawa penanda `synthetic: true`, label
dataset, dan seed, supaya data uji tidak pernah tertukar dengan data sungguhan
di basis data Anda. Penanda ini bisa dimatikan lewat setelan, khusus untuk
menguji apakah detektor Anda tetap bekerja tanpa petunjuk metadata. Di sisi
BLE, karakteristik Manufacturer Name menyebut `SimTrack Lab (synthetic)`.

---

## Cara build

1. Buka folder `SimTrackLab/` di Android Studio (Ladybug atau lebih baru).
2. Biarkan Gradle sync — semua dependensi diambil dari Maven Central & Google.
3. Run ke perangkat / emulator. `minSdk 24`, `targetSdk 35`.

Tidak ada API key sama sekali. Peta memakai OpenStreetMap lewat osmdroid,
routing memakai server demo OSRM publik, elevasi memakai Open-Meteo.

Dari command line (butuh Android SDK terpasang dan `local.properties` yang
menunjuk ke sana):

```bash
cd SimTrackLab
gradle wrapper        # sekali saja, untuk membuat ./gradlew
./gradlew assembleDebug
```

---

## Alur pemakaian

| Tab | Isi |
|---|---|
| **Peta** | Ketuk peta untuk menaruh waypoint. Tekan lama untuk menghapus titik terakhir. "Ikuti jalan" mengirim waypoint ke OSRM agar jalur menempel ke jalan sungguhan. "Ambil elevasi" mengisi ketinggian dari DEM. "Pulang-pergi" melipat rute. "Pakai jalur ini" mengunci rute untuk simulasi. |
| **Atlet** | Umur, jenis kelamin, berat, tinggi, level kebugaran, rumus HRmax, HR istirahat, VO2max, dan tiga parameter karakter jantung. Panel bawah langsung menampilkan HRmax, HR reserve, VO2max, dan batas kelima zona. |
| **Simulasi** | Jenis aktivitas, pola usaha, cuaca, realisme GPS, jumlah putaran, seed, label dataset. "Generate langsung" menghitung seluruh sesi seketika. "Putar real-time" menjalankannya 1 sampel/detik lewat foreground service (bisa dipercepat sampai 120x, kecuali saat lokasi tiruan aktif). |
| **Sistem** | Menyalakan lokasi tiruan tingkat sistem dan siaran BLE Heart Rate. Cek kesiapan, pintasan ke Opsi pengembang, permintaan izin runtime, uji cepat kirim satu titik tanpa menjalankan simulasi, dan panel status yang menyegarkan sendiri (jumlah posisi terkirim, pelanggan BLE, notifikasi, BPM terakhir). |
| **Hasil** | Ringkasan gaya Strava, grafik HR/kecepatan/elevasi, waktu per zona, tombol simpan GPX+TCX+JSON, bagikan, dan kirim ke server. |
| **Server** | Endpoint, bearer token, kunci HMAC, base URL OSRM, kirim-otomatis. Ada tombol untuk melihat contoh payload. |

---

## Model fisiologi

Semua angka berasal dari persamaan yang bisa dirujuk, bukan konstanta karangan.

| Besaran | Sumber |
|---|---|
| HR maksimum | Tanaka 2001 (`208 − 0.7 × umur`), Gellish 2007, Gulati 2010 (wanita), Fox 1971 |
| Zona & intensitas | Karvonen — Heart Rate Reserve |
| VO2max prediksi | Uth–Sørensen–Overgaard–Pedersen 2004 (`15.3 × HRmax/HRrest`), dicampur nilai referensi populasi menurut umur & jenis kelamin |
| Kebutuhan VO2 | ACSM Metabolic Equations (lari & jalan) |
| Biaya energi lereng | Minetti dkk. 2002, `Cr(i) = 155.4i⁵ − 30.4i⁴ − 43.3i³ + 46.3i² + 19.5i + 3.6` J/kg/m |
| Kalori dari HR | Keytel dkk. 2005 (koefisien terpisah pria/wanita), dikurangi metabolisme basal agar sebanding dengan "active calories" |
| Power sepeda | Model gaya klasik: rolling resistance + gravitasi + drag aerodinamis / efisiensi drivetrain |
| Running power | Daya metabolik Minetti × efisiensi mekanis + komponen hambatan udara |

### Yang membuat datanya tidak terlihat dibuat-buat

Angka rata-rata mudah dipalsukan; yang sulit adalah **perilakunya**. Engine ini
memodelkan enam hal yang biasanya hilang dari data karangan:

1. **Kelambatan jantung.** HR mengejar beban sebagai sistem orde satu dengan
   konstanta waktu ~20–40 detik, dan pemulihan lebih lambat daripada kenaikan.
   Akibatnya HR selalu tertinggal di belakang kecepatan — bisa diukur dengan
   korelasi silang, dan puncaknya jatuh di lag positif, bukan nol.
2. **Cardiac drift.** Pada usaha yang sama, HR merambat naik beberapa bpm per
   jam. Ini yang bikin nilai *aerobic decoupling* keluar di kisaran 2–8% seperti
   data asli, bukan 0.0% yang mustahil.
3. **Usaha yang konstan, bukan kecepatan.** Persamaan ACSM dibalik: dari
   intensitas target dan gradien saat itu dicari kecepatannya. Pelari otomatis
   melambat di tanjakan dan mempercepat di turunan, dengan besaran yang sesuai
   kurva Minetti.
4. **Kelelahan & panas.** Kecepatan yang bisa dipertahankan turun seiring
   akumulasi beban di atas ambang; suhu dan kelembapan menambah beban
   kardiovaskular pada usaha yang sama.
5. **Derau GPS dua komponen.** Hanyutan berkorelasi (multipath) yang bergerak
   halus, ditambah derau putih per-fix. Kalau hanya komponen pertama yang ada,
   selisih koordinat antar sampel berulang dan langsung ketahuan sebagai hasil
   interpolasi. Dengan keduanya, jarak hasil hitung ulang dari koordinat
   melebihi jarak sebenarnya sekitar 3–8% — persis seperti jam olahraga betulan.
6. **Jeda dan kehilangan sinyal.** Berhenti di persimpangan dengan sebaran
   eksponensial, dan sesekali kehilangan fix.

### Kombinasi

Kombinasi yang bisa dihasilkan bukan satu template: 6 jenis aktivitas × 13 pola
usaha × 5 level kebugaran × 5 rumus HRmax × umur/berat/tinggi kontinu × cuaca ×
tiga parameter karakter jantung × seed. Dua profil berbeda pada rute dan usaha
yang identik menghasilkan jejak HR yang jelas berbeda.

### Keterulangan

Seed yang sama + konfigurasi yang sama = jejak yang sama persis, sampai ke digit
koordinat. Ini yang membuat regression test di sisi server mungkin dilakukan.

---

## Format keluaran

- **GPX 1.1** dengan Garmin `TrackPointExtension` (hr, cad, atemp) — diterima
  Strava, Garmin Connect, Golden Cheetah.
- **TCX** dengan jarak kumulatif, kecepatan, watt, kalori.
- **JSON** bergaya *streams* Strava: satu larik per kanal, semuanya sejajar
  indeksnya. Mudah dimuat langsung ke pandas/numpy.

```jsonc
{
  "schemaVersion": 1,
  "generator": "SimTrackLab/1.0",
  "provenance": {
    "synthetic": true,
    "datasetLabel": "sim-default",
    "seed": 20260901,
    "streamHash": "e246fe5e…"
  },
  "athlete":     { "ageYears": 30, "sex": "MALE", "hrMax": 187, "hrRest": 64, "vo2max": 43.4, … },
  "environment": { "temperatureC": 28, "humidityPct": 75, … },
  "session":     { "activityType": "RUN", "effortPreset": "EASY", "sampleHz": 1, … },
  "summary":     { "distanceM": 6420, "avgHr": 138, "decouplingPct": 2.6, "hrZoneSeconds": [...], … },
  "streams":     { "n": 3510, "time": [...], "lat": [...], "lng": [...], "heartrate": [...], "watts": [...] }
}
```

Header yang ikut dikirim:

```
X-SimTrack-Synthetic: true
X-SimTrack-Dataset:   <label>
X-SimTrack-Generator: SimTrackLab/1.0
X-SimTrack-Signature: <HMAC-SHA256 hex atas body mentah>   (bila kunci diisi)
Authorization:        Bearer <token>                        (bila token diisi)
```

---

## Contoh server penerima

`server-example/receiver.py` — Flask, satu berkas. Memverifikasi HMAC, menyimpan
payload, dan menjalankan sembilan pemeriksaan plausibilitas sebagai kerangka
logika deteksi Anda:

```bash
pip install flask
SIMTRACK_HMAC=rahasia python server-example/receiver.py
```

Lalu di tab **Server** aplikasi, isi endpoint dengan
`http://<ip-lokal-komputer>:8000/v1/activities/ingest` dan kunci HMAC yang sama.

Pemeriksaan yang dijalankan:

| Pemeriksaan | Apa yang ditangkap |
|---|---|
| panjang stream seragam | payload cacat |
| jarak vs koordinat | jarak yang dilaporkan tidak cocok dengan hasil hitung ulang; selisih **0%** justru mencurigakan karena jejak GPS asli selalu lebih panjang |
| kecepatan puncak & percepatan | lompatan yang tidak mungkin dilakukan tubuh |
| variabilitas HR | HR datar (sd < 1.5 bpm) berarti dikarang |
| keterlambatan HR | korelasi silang HR↔kecepatan yang memuncak di lag 0 berarti HR dihitung sebagai fungsi seketika dari kecepatan |
| aerobic decoupling | 0.0% persis berarti tidak ada cardiac drift sama sekali |
| presisi koordinat | selisih antar sampel yang berulang menandakan interpolasi murni |
| profil elevasi | lompatan ketinggian yang tidak realistis |

Catatan penting: pemeriksaan yang sama juga akan menandai **data asli yang
rusak** — jam kehilangan sinyal, strap HR lepas. Pakai sebagai sinyal berbobot,
jangan sebagai vonis tunggal.

---

## Menjalankan engine tanpa perangkat

`tools/jvm-harness/` berisi tiga kelas JVM biasa yang memakai paket `model`,
`engine`, `export`, dan `ble/HeartRateMeasurement` langsung — berguna untuk
membangkitkan dataset besar di komputer atau memeriksa kalibrasi setelah
mengubah rumus.

```bash
cd SimTrackLab
javac -d /tmp/simclasses \
  $(find app/src/main/java/com/alimoto/simtracklab/model \
        app/src/main/java/com/alimoto/simtracklab/engine \
        app/src/main/java/com/alimoto/simtracklab/export -name '*.java') \
  app/src/main/java/com/alimoto/simtracklab/ble/HeartRateMeasurement.java \
  tools/jvm-harness/*.java
java -cp /tmp/simclasses EngineTest    # tabel kalibrasi lintas umur & level kebugaran
java -cp /tmp/simclasses ExportTest    # tulis /tmp/out.gpx, out.tcx, out.json
java -cp /tmp/simclasses BleHrTest     # verifikasi paket BLE 0x2A37 terhadap spesifikasi
```

---

## Struktur

```
app/src/main/java/com/alimoto/simtracklab/
├── model/      AthleteProfile, ActivityType, EffortPreset, Route, TrackSample, ...
├── engine/     Physiology, HeartRateModel, PacingModel, RouteWalker, ActivitySimulator, Rng
├── route/      OsrmRouteService (snap-to-road), ElevationService, PolylineDecoder, Http
├── export/     GpxWriter, TcxWriter, JsonExporter
├── net/        ActivityUploader (HMAC + bearer)
├── ble/        HeartRateGattServer (peripheral 0x180D), HeartRateMeasurement (paket 0x2A37)
├── data/       AppPrefs, ActivityStore
├── sim/        SimSession, SimulationService, SystemSinks, MockLocationInjector
└── ui/         MainActivity + 6 fragment, ChartView, FormBuilder
```

Paket `model`, `engine`, `export`, dan kelas `ble/HeartRateMeasurement` sengaja
bebas dependensi Android, jadi bisa dikompilasi dan diuji dengan `javac` biasa.

Aliran datanya satu arah:

```
Route + SimulationConfig
        │
        ▼
  ActivitySimulator.tick()  ──►  TrackSample (1 per detik)
        │
        ├──► SimSession.Listener  ──►  UI (grafik, angka langsung)
        │
        └──► SimulationService    ──►  SystemSinks
                                          ├── MockLocationInjector  → provider gps/network/fused
                                          └── HeartRateGattServer   → notifikasi BLE 0x2A37

  setelah selesai: SimulatedActivity ──► GpxWriter / TcxWriter / JsonExporter
                                     └─► ActivityUploader → backend Anda
```

---

## Batasan yang perlu diketahui

- Server demo OSRM publik dibatasi lajunya dan tidak dijamin untuk produksi.
  Untuk pemakaian rutin, jalankan OSRM sendiri lalu ganti base URL di tab Server.
- Elevasi Open-Meteo berbasis DEM ~90 m; untuk jalanan kota resolusinya kasar,
  jadi profilnya dihaluskan sebelum dipakai.
- Persamaan ACSM valid pada rentang kecepatan tertentu (jalan 1.9–4 mph, lari
  di atas 5 mph). Di luar itu hasilnya diekstrapolasi dan dibatasi oleh plafon
  kemampuan menurut level kebugaran.
- Running power adalah pendekatan; tidak ada standar terbuka yang disepakati
  untuk daya lari, jadi angkanya sebanding-satu-sama-lain, bukan setara Stryd.
- `usesCleartextTraffic="true"` aktif supaya endpoint HTTP lokal bisa dipakai
  saat pengembangan. Matikan sebelum rilis.
