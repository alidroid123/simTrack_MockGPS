# TrailPulse

Aplikasi Android (Java) untuk **membangkitkan aktivitas olahraga sintetis yang
masuk akal secara fisiologis** — pilih jalur di peta, atur profil atlet dan pola
usaha, lalu aplikasi menghasilkan jejak GPS + detak jantung + cadence + power +
kalori per detik, lalu mengekspornya ke TCX. Selain aktivitas
berbasis rute (jalan, lari, sepeda, ...), ada **Workout** — latihan di tempat
tanpa rute (HIIT, Tabata, angkat beban, treadmill, sepeda statis, rowing, yoga,
dll.) lengkap dengan ronde, set, repetisi, beban, dan setelan alat.

Dipakai untuk: mengembangkan dan menguji aplikasi pelacak aktivitas buatan
sendiri tanpa harus benar-benar lari 20 km tiap kali menguji, dan untuk
membuat dataset uji yang bentuknya terkendali.

---

## Tiga jalur keluar

Hasil simulasi bisa keluar lewat tiga jalur, dan ketiganya punya sifat yang
sangat berbeda. Pilih sesuai yang mau Anda uji.

### 1. Berkas — menguji parser & analisis

TCX, disimpan atau dibagikan dari halaman **Hasil** dan **Riwayat**. Tidak
menyentuh apa pun di luar aplikasi ini. Ini jalur untuk menguji parser, aturan
validasi, dan analisis Anda sendiri.

### 2. Lokasi tiruan tingkat sistem — menguji aplikasi Android Anda

Halaman **Perangkat** (mode Lanjutan) → "Aktifkan lokasi tiruan", atau sakelar
"Kirim posisi sebagai lokasi tiruan HP" di halaman Simulasi (mode Sederhana). Memakai API resmi Android
(`LocationManager.addTestProvider` / `setTestProviderLocation`) yang memang
disediakan platform supaya pengembang bisa menguji aplikasi berbasis lokasi
tanpa berpindah tempat. Posisi disuntikkan ke provider `gps`, `network`, dan
`fused` (API 31+), jadi aplikasi yang memakai `LocationManager` maupun
`FusedLocationProviderClient` sama-sama menerimanya.

Syarat di perangkat:

1. Opsi pengembang aktif
2. Opsi pengembang → **"Pilih aplikasi lokasi tiruan"** → TrailPulse
3. Izin lokasi presisi diberikan ke aplikasi ini

Tombol "Cek kesiapan" di halaman Perangkat / Simulasi memeriksa ketiganya dan menyebutkan mana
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

Halaman **Perangkat** → "Siarkan BPM lewat BLE" (atau sakelarnya di halaman Simulasi). HP menjadi peripheral Bluetooth LE
yang mengimplementasikan **Heart Rate Service** resmi Bluetooth SIG
(UUID `0x180D`). Bagi aplikasi kebugaran mana pun, perangkat ini tampak persis
seperti chest strap: dipindai, dipasangkan, lalu berlangganan notifikasi
Heart Rate Measurement seperti biasa. Paketnya membawa RR-Interval juga,
sehingga aplikasi yang menghitung HRV tetap dapat data.

Dua batasan yang nyata dan tidak bisa dihindari:

- Stack Bluetooth Android umumnya **tidak** memantulkan siaran ke dirinya
  sendiri. Aplikasi di HP yang sama biasanya tidak akan menemukan peripheral
  ini. Jalankan TrailPulse di satu HP, aplikasi yang diuji di HP kedua.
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
BLE, karakteristik Manufacturer Name menyebut `TrailPulse (synthetic)`.

---

## Cara build

1. Buka folder `TrailPulse/` di Android Studio (Ladybug atau lebih baru).
2. Biarkan Gradle sync — semua dependensi diambil dari Maven Central & Google.
3. Run ke perangkat / emulator. `minSdk 24`, `targetSdk 35`.

Tidak ada API key sama sekali. Peta memakai OpenStreetMap lewat osmdroid,
routing memakai server demo OSRM publik. Elevasi (urutan paling akurat dulu):
Copernicus GLO-30 langsung dari AWS Open Data → cadangan 1 SRTM 30 m
(OpenTopoData) → cadangan 2 Copernicus GLO-90 (Open-Meteo). Elevasi rute baru
diambil saat **Pakai jalur ini** ditekan, bukan setiap titik diubah; sebelumnya
peta menampilkan profil perkiraan.

Dari command line (butuh Android SDK terpasang dan `local.properties` yang
menunjuk ke sana):

```bash
cd TrailPulse
gradle wrapper        # sekali saja, untuk membuat ./gradlew
./gradlew assembleDebug
```

---

## Alur pemakaian

Navigasi memakai bilah bawah (tanpa tab bertingkat). Ikon setelan (⚙) di toolbar
berpindah antara dua mode; pilihannya tersimpan.

- **Sederhana** (bawaan) — tiga halaman: **Rute → Simulasi → Hasil**. Form
  hanya memuat setelan inti, profil singkat (umur, jenis kelamin, berat, level
  kebugaran), dan sakelar keluaran perangkat. Setelan lanjutan tetap dipakai
  apa adanya dari penyimpanan — tidak ada fungsi yang hilang, hanya disembunyikan.
- **Lanjutan** — lima halaman: **Rute, Atlet, Simulasi, Hasil, Perangkat**,
  dengan semua parameter dan dialog konfirmasi berisi ringkasan setelan.

| Halaman | Isi |
|---|---|
| **Rute** | Ketuk peta untuk menaruh waypoint, Undo, Kosongkan, Pulang-pergi, "Pakai jalur" (lalu ke Simulasi lewat snackbar). Mode Lanjutan menambah "Ikuti jalan" (OSRM) on/off dan "Gambar bebas". Tidak dibutuhkan untuk Workout. |
| **Atlet** *(Lanjutan)* | Umur, jenis kelamin, berat, tinggi, level kebugaran, rumus HRmax, HR istirahat, VO2max, dan tiga parameter karakter jantung, dengan panel HRmax/HRR/zona. |
| **Simulasi** | Jenis aktivitas (termasuk Workout), pola usaha atau parameter workout, perkiraan, monitor langsung. "Generate" menghitung seluruh sesi seketika; "Putar" menjalankannya 1 sampel/detik lewat foreground service. Lanjutan menambah cuaca, realisme GPS, seed, label dataset, percepatan pemutaran. |
| **Hasil** | Ringkasan (ringkas di Sederhana, lengkap di Lanjutan), grafik, waktu per zona, simpan & bagikan TCX, tombol **Riwayat**. |
| **Perangkat** *(Lanjutan)* | Lokasi tiruan & BLE Heart Rate: cek kesiapan, izin, uji cepat satu titik, status langsung; base URL OSRM; pintasan ke Mock Lokasi titik statis. |

Tombol header (ikon + label): **Tersimpan** — rute tersimpan, hanya di halaman
Rute (ketuk untuk memuat, 🗑 per baris atau "Hapus semua"); **Riwayat**;
**Tema** (Ikuti sistem / Terang / Gelap); **Mode**; dan **Menu** berisi Mock
Lokasi titik statis dan Keluar. Halaman Riwayat dan Mock Lokasi juga punya
tombol **Tema** (dan **Riwayat** di Mock Lokasi) di header-nya.

**Simpan di halaman Hasil:** pilih tanggal & jam mulai (detiknya diacak ±75 dtk)
→ berkas TCX ditulis ke
`Download/TrailPulse` (Android 10+ lewat MediaStore tanpa izin; Android 7–9
meminta izin penyimpanan sekali). Salinan internal tetap masuk Riwayat.

### Workout

Pilih jenis **Workout / gym** di halaman Simulasi. Jenis yang tersedia:
HIIT, Tabata, Circuit, angkat beban, kalistenik, functional, tinju, lompat
tali, aerobik/senam, yoga, pilates, elliptical, stair climber, treadmill,
sepeda statis (spinning), dan rowing machine — plus olahraga permainan: tenis
meja, bulu tangkis, bola voli, sepak takraw, tenis lapangan, padel, squash,
bola basket, futsal, dan sepak bola. Masing-masing punya nilai bawaan yang
wajar; tingkat **Ringan / Sedang / Berat** menskalakan intensitas dan beban.

Olahraga permainan berjalan per set/game/babak/kuarter. Di dalam tiap set,
reli (bola hidup) bergantian dengan jeda antar poin, sesekali jeda panjang
(time-out, pindah sisi). Tiap reli punya lama, intensitas, kecepatan gerak, dan
tempo langkah sendiri, jadi HR naik-turun seperti pertandingan sungguhan. Hasil
mencatat jumlah reli, langkah, dan jarak gerak di lapangan.

Semua durasi diacak sedikit di sekitar angka yang dipilih: fase, istirahat,
repetisi per set, beban per interval, lama set permainan, dan beberapa detik
sebelum stop ditekan — tidak pernah pas di menit bulat. Istirahat mengikuti
tubuh: set beban / jeda antar ronde baru berakhir setelah HR cukup turun (molor
acak s.d. ±45%), sesi bertimer (HIIT, Tabata, ...) hanya sesekali telat
beberapa detik, dan di olahraga permainan jeda antar poin molor saat napas
masih tersengal.

| Parameter (mode Lanjutan) | Berlaku untuk |
|---|---|
| Pemanasan / pendinginan (menit) | semua |
| Ronde/gerakan, interval/set per ronde, kerja & istirahat (detik), istirahat antar ronde | jenis interval & beban |
| Durasi blok inti (menit), sakelar "Pola interval" | jenis kontinu (yoga, elliptical, treadmill, ...) |
| Repetisi per set, tempo, beban (kg) | angkat beban, kalistenik |
| Kecepatan kerja/istirahat (km/j), tanjakan (%) | treadmill (persamaan ACSM) |
| Daya kerja (W), cadence/stroke rate, daya istirahat (%) | sepeda statis, rowing |
| Intensitas kerja & istirahat (% HRR) | jenis tanpa alat |
| Jumlah set/babak, durasi per set (menit), jeda antar set; intensitas saat reli & di sela poin | olahraga permainan |

Mode Sederhana cukup: jenis workout, tingkat, dan jumlah ronde/gerakan (atau
durasi inti). Posisi dilaporkan diam di **satu titik** yang dipilih di kartu
"📍 Lokasi workout" (geser peta dengan pin di tengah, "Lokasi saya", atau
"Samakan dengan awal jalur"); elevasinya diisi otomatis dari DEM yang sama.
Selama belum dipilih, titiknya mengikuti awal jalur aktif / titik Mock Lokasi. Hasilnya mencatat fase (pemanasan/kerja/istirahat/...),
waktu kerja, jumlah blok kerja, repetisi dan volume angkat; TCX bersport
Running/Biking/Other tanpa posisi (cocok untuk sesi indoor).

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

### Setiap aktivitas unik

Bawaannya, setiap **Generate** / **Putar** memakai seed acak baru, jadi jeda,
durasi, reli, repetisi, dan derau HR selalu berbeda walau setelannya sama.
Jeda di jalan juga mengikuti tubuh: jenisnya diacak (lampu merah/menyeberang,
minum/tali sepatu — lebih lama saat capek, atau ambil napas yang baru selesai
setelah HR turun), dan HR yang terlalu lama di ambang batas bisa memaksa
berhenti sebentar.

Untuk pengujian yang harus bisa diulang, nyalakan **Kunci seed** (mode
Lanjutan): seed yang sama + konfigurasi yang sama = jejak yang sama persis,
sampai ke digit koordinat.

---

## Format keluaran

Satu-satunya format ekspor adalah **TCX** (Garmin Training Center v2):
waktu, HR, jarak kumulatif, kecepatan, cadence, watt, dan kalori per titik.
Total langkah ada di ekstensi Lap resmi Garmin (`ns3:LX/ns3:Steps`, beserta
AvgSpeed/AvgRunCadence/MaxRunCadence/AvgWatts/MaxWatts); sesi dengan >60.000
langkah dipecah jadi beberapa Lap karena tipe skemanya maks. 65.535. Workout
ditulis tanpa `Position` (sesi di satu tempat). Penanda data sintetis
(Notes + Extensions) mengikuti sakelar di mode Lanjutan.

Di dalam aplikasi, ringkasan JSON privat disimpan terpisah
(`files/activities-meta/`) hanya untuk halaman Riwayat — bukan ekspor.

---

## Menjalankan engine tanpa perangkat

`tools/jvm-harness/` berisi tiga kelas JVM biasa yang memakai paket `model`,
`engine`, `export`, dan `ble/HeartRateMeasurement` langsung — berguna untuk
membangkitkan dataset besar di komputer atau memeriksa kalibrasi setelah
mengubah rumus.

```bash
cd TrailPulse
javac -d /tmp/simclasses \
  $(find app/src/main/java/com/alimoto/trailpulse/model \
        app/src/main/java/com/alimoto/trailpulse/engine \
        app/src/main/java/com/alimoto/trailpulse/export -name '*.java') \
  app/src/main/java/com/alimoto/trailpulse/ble/HeartRateMeasurement.java \
  tools/jvm-harness/*.java
java -cp /tmp/simclasses EngineTest    # tabel kalibrasi lintas umur & level kebugaran
java -cp /tmp/simclasses ExportTest    # tulis /tmp/out.gpx, out.tcx, out.json
java -cp /tmp/simclasses BleHrTest     # verifikasi paket BLE 0x2A37 terhadap spesifikasi
```

---

## Struktur

```
app/src/main/java/com/alimoto/trailpulse/
├── model/      AthleteProfile, ActivityType, EffortPreset, WorkoutKind, WorkoutConfig, Route, TrackSample, ...
├── engine/     Physiology, HeartRateModel, PacingModel, RouteWalker, ActivitySimulator,
│               WorkoutSimulator, Simulator (antarmuka bersama), Rng
├── route/      OsrmRouteService (snap-to-road), ElevationService, PolylineDecoder, Http
├── export/     GpxWriter, TcxWriter, JsonExporter
├── ble/        HeartRateGattServer (peripheral 0x180D), HeartRateMeasurement (paket 0x2A37)
├── data/       AppPrefs, ActivityStore, ResultStore, RouteStore
├── sim/        SimSession, SimulationService, SystemSinks, MockLocationInjector
├── MainActivity (login + bilah navigasi bawah + mode), SubPageActivity (Riwayat, Mock Lokasi)
└── ui/         fragment per halaman, ChartView, FormBuilder, BottomActionBar
```

Paket `model`, `engine`, `export`, dan kelas `ble/HeartRateMeasurement` sengaja
bebas dependensi Android, jadi bisa dikompilasi dan diuji dengan `javac` biasa.

Aliran datanya satu arah:

```
Route + SimulationConfig            (Workout: SimulationConfig.workout, tanpa Route)
        │
        ▼
  ActivitySimulator / WorkoutSimulator .tick()  ──►  TrackSample (1 per detik)
        │
        ├──► SimSession.Listener  ──►  UI (grafik, angka langsung)
        │
        └──► SimulationService    ──►  SystemSinks
                                          ├── MockLocationInjector  → provider gps/network/fused
                                          └── HeartRateGattServer   → notifikasi BLE 0x2A37

  setelah selesai: SimulatedActivity ──► GpxWriter / TcxWriter / JsonExporter
```

---

## Batasan yang perlu diketahui

- Server demo OSRM publik dibatasi lajunya dan tidak dijamin untuk produksi.
  Untuk pemakaian rutin, jalankan OSRM sendiri lalu ganti base URL di halaman Perangkat.
- Copernicus adalah DSM (permukaan: atap & tajuk pohon ikut terukur), jadi di
  tengah kota/hutan lebat nilainya bisa sedikit di atas tanah; profil dihaluskan
  ±25 m (GLO-30) sebelum dipakai. Ubin GLO-30 yang dilewati diunduh sekali
  (±1-3 MB per ubin ~30 × 30 km) lalu disimpan di cache aplikasi.
- Persamaan ACSM valid pada rentang kecepatan tertentu (jalan 1.9–4 mph, lari
  di atas 5 mph). Di luar itu hasilnya diekstrapolasi dan dibatasi oleh plafon
  kemampuan menurut level kebugaran.
- Running power adalah pendekatan; tidak ada standar terbuka yang disepakati
  untuk daya lari, jadi angkanya sebanding-satu-sama-lain, bukan setara Stryd.
- `usesCleartextTraffic="true"` aktif supaya OSRM lokal lewat HTTP bisa dipakai
  saat pengembangan. Matikan sebelum rilis.
