#!/usr/bin/env python3
"""
Contoh penerima di sisi server untuk SimTrack Lab.

Menjalankan tiga hal:
  1. Menerima POST JSON dari aplikasi.
  2. Memverifikasi HMAC-SHA256 atas body mentah (kalau kunci dipasang).
  3. Menjalankan sekumpulan pemeriksaan plausibilitas atas stream yang masuk,
     lalu mengembalikan skornya. Ini kerangka untuk logika deteksi Anda:
     tambah, ganti, atau buang aturan sesuai kebutuhan.

Jalankan:
    pip install flask
    python receiver.py                  # default 0.0.0.0:8000
    SIMTRACK_HMAC=rahasia python receiver.py

Di aplikasi, isi Endpoint dengan:
    http://<ip-komputer-anda>:8000/v1/activities/ingest
(HP dan komputer harus di jaringan yang sama; ip lokal, bukan localhost.)
"""

import hashlib
import hmac
import json
import math
import os
import statistics
import time
from pathlib import Path

from flask import Flask, jsonify, request

app = Flask(__name__)

SECRET = os.environ.get("SIMTRACK_HMAC", "")
STORE = Path(os.environ.get("SIMTRACK_STORE", "./received"))
STORE.mkdir(exist_ok=True)

EARTH_R = 6371008.8


# --------------------------------------------------------------------------
# util geodesi

def haversine(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_R * math.asin(min(1.0, math.sqrt(a)))


# --------------------------------------------------------------------------
# pemeriksaan plausibilitas
#
# Tiap pemeriksaan mengembalikan (nama, lolos, keterangan). Yang menarik dari
# daftar ini: pemeriksaan yang sama juga menangkap data ASLI yang rusak
# (jam mati sinyal, sensor HR lepas), jadi jangan langsung disamakan dengan
# "palsu" - pakai sebagai sinyal, bukan vonis.

def check_stream_lengths(s):
    lens = {k: len(v) for k, v in s.items() if isinstance(v, list)}
    ok = len(set(lens.values())) <= 1
    return "panjang stream seragam", ok, str(lens)


def check_distance_consistency(d):
    s = d["streams"]
    lat, lng = s["lat"], s["lng"]
    recomputed = sum(haversine(lat[i - 1], lng[i - 1], lat[i], lng[i])
                     for i in range(1, len(lat)))
    reported = d["summary"]["distanceM"]
    diff = abs(recomputed - reported) / max(1.0, reported)
    # jejak GPS berderau selalu lebih panjang daripada jarak sebenarnya;
    # selisih 0% justru mencurigakan, dan >15% berarti ada yang tidak beres
    ok = 0.002 < diff < 0.15
    return ("jarak vs koordinat", ok,
            f"dilaporkan {reported:.0f} m, dihitung ulang {recomputed:.0f} m ({diff*100:+.1f}%)")


def check_speed_limits(d):
    s = d["streams"]
    vmax = max(s["velocity"]) if s["velocity"] else 0
    ok = vmax < 15.0  # 54 km/j; untuk sepeda naikkan ambangnya
    return "kecepatan puncak wajar", ok, f"{vmax:.1f} m/s"


def check_acceleration(d):
    s = d["streams"]
    v, t = s["velocity"], s["time"]
    spikes = 0
    for i in range(1, len(v)):
        dt = max(1e-3, t[i] - t[i - 1])
        if abs(v[i] - v[i - 1]) / dt > 4.0:      # > 4 m/s^2 tidak manusiawi
            spikes += 1
    ok = spikes <= max(2, len(v) * 0.002)
    return "percepatan wajar", ok, f"{spikes} lonjakan"


def check_hr_variability(d):
    hr = [x for x in d["streams"]["heartrate"] if x > 0]
    if len(hr) < 30:
        return "variabilitas HR", False, "sampel HR terlalu sedikit"
    sd = statistics.pstdev(hr)
    # HR asli tidak pernah datar. sd < 1.5 bpm sepanjang sesi = dibuat-buat.
    ok = sd > 1.5
    return "variabilitas HR", ok, f"sd {sd:.1f} bpm, rentang {min(hr)}-{max(hr)}"


def check_hr_lag(d):
    """HR harus TERTINGGAL di belakang kecepatan, bukan sinkron sempurna.

    Korelasi silang HR terhadap kecepatan mestinya memuncak pada lag positif
    (belasan sampai puluhan detik). Data yang dikarang dengan HR = f(kecepatan)
    seketika akan memuncak di lag 0.
    """
    s = d["streams"]
    hr = s["heartrate"]
    v = s["velocity"]
    n = min(len(hr), len(v))
    if n < 200:
        return "keterlambatan HR", True, "sesi terlalu pendek untuk diuji"

    def corr(lag):
        a = v[: n - lag]
        b = hr[lag:n]
        if len(a) < 50:
            return 0
        ma, mb = statistics.fmean(a), statistics.fmean(b)
        num = sum((x - ma) * (y - mb) for x, y in zip(a, b))
        da = math.sqrt(sum((x - ma) ** 2 for x in a))
        db = math.sqrt(sum((y - mb) ** 2 for y in b))
        return num / (da * db) if da and db else 0

    lags = range(0, 91, 5)
    scores = {lag: corr(lag) for lag in lags}
    best = max(scores, key=scores.get)
    ok = best >= 5
    return ("keterlambatan HR", ok,
            f"korelasi puncak pada lag {best} dtk (r={scores[best]:.2f})")


def check_decoupling(d):
    dec = d["summary"].get("decouplingPct", 0)
    ok = abs(dec) > 0.3
    return ("aerobic decoupling", ok,
            f"{dec:+.1f}% (0.0% persis berarti HR tidak merambat sama sekali)")


def check_coordinate_precision(d):
    """Koordinat asli berderau di digit terakhir. Nilai yang terlalu 'bulat'
    atau berjarak sama persis menandakan hasil interpolasi."""
    lat = d["streams"]["lat"]
    if len(lat) < 50:
        return "presisi koordinat", True, "sampel sedikit"
    steps = [abs(lat[i] - lat[i - 1]) for i in range(1, min(400, len(lat)))]
    uniq = len(set(round(x, 8) for x in steps))
    ok = uniq > len(steps) * 0.5
    return "presisi koordinat", ok, f"{uniq} nilai selisih unik dari {len(steps)}"


def check_elevation_smoothness(d):
    ele = d["streams"]["altitude"]
    if len(ele) < 20:
        return "profil elevasi", True, "sampel sedikit"
    jumps = sum(1 for i in range(1, len(ele)) if abs(ele[i] - ele[i - 1]) > 3.0)
    ok = jumps < len(ele) * 0.02
    return "profil elevasi", ok, f"{jumps} lompatan > 3 m"


CHECKS = [
    lambda d: check_stream_lengths(d["streams"]),
    check_distance_consistency,
    check_speed_limits,
    check_acceleration,
    check_hr_variability,
    check_hr_lag,
    check_decoupling,
    check_coordinate_precision,
    check_elevation_smoothness,
]


# --------------------------------------------------------------------------
# endpoint

@app.post("/v1/activities/ingest")
def ingest():
    raw = request.get_data()

    # 1. verifikasi tanda tangan
    signature_state = "tidak dipakai"
    if SECRET:
        sent = request.headers.get("X-SimTrack-Signature", "")
        expected = hmac.new(SECRET.encode(), raw, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(sent, expected):
            return jsonify(ok=False, error="tanda tangan tidak cocok"), 401
        signature_state = "cocok"

    try:
        d = json.loads(raw)
    except json.JSONDecodeError as e:
        return jsonify(ok=False, error=f"JSON tidak valid: {e}"), 400

    # 2. penanda eksplisit dari alat
    declared = {
        "header_synthetic": request.headers.get("X-SimTrack-Synthetic"),
        "header_dataset": request.headers.get("X-SimTrack-Dataset"),
        "body_synthetic": d.get("provenance", {}).get("synthetic"),
        "seed": d.get("provenance", {}).get("seed"),
    }

    # 3. pemeriksaan plausibilitas
    results = []
    for fn in CHECKS:
        try:
            name, ok, detail = fn(d)
        except Exception as e:                       # noqa: BLE001
            name, ok, detail = getattr(fn, "__name__", "check"), False, f"error: {e}"
        results.append({"check": name, "pass": bool(ok), "detail": detail})

    failed = [r for r in results if not r["pass"]]
    verdict = "plausible" if not failed else ("mencurigakan" if len(failed) <= 2 else "tidak plausible")

    # 4. simpan
    name = f"{int(time.time())}-{d.get('summary', {}).get('activityId', 'noid')[:8]}.json"
    (STORE / name).write_bytes(raw)

    summary = d.get("summary", {})
    print(f"[{name}] {summary.get('name')} | {summary.get('distanceM', 0)/1000:.2f} km | "
          f"HR {summary.get('avgHr')} | tanda tangan {signature_state} | {verdict}")
    for r in results:
        print(f"   {'OK ' if r['pass'] else 'GAGAL'} {r['check']}: {r['detail']}")

    return jsonify(
        ok=True,
        stored_as=name,
        signature=signature_state,
        declared=declared,
        verdict=verdict,
        checks=results,
    )


@app.get("/health")
def health():
    return jsonify(ok=True, received=len(list(STORE.glob("*.json"))))


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8000"))
    print(f"Menunggu di 0.0.0.0:{port}  (HMAC {'aktif' if SECRET else 'nonaktif'})")
    app.run(host="0.0.0.0", port=port)
