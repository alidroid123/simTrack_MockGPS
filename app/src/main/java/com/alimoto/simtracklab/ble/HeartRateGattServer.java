package com.alimoto.simtracklab.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Build;
import android.os.ParcelUuid;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Menyiarkan detak jantung simulasi sebagai perangkat Bluetooth LE standar.
 *
 * Ini bukan hook atau tambalan ke aplikasi lain: yang dibuat adalah peripheral
 * BLE yang mengimplementasikan <b>Heart Rate Service</b> resmi Bluetooth SIG
 * (UUID 0x180D). Bagi aplikasi kebugaran mana pun, perangkat ini tampak persis
 * seperti chest strap Polar atau Garmin - mereka memindai, memasangkan, lalu
 * berlangganan notifikasi Heart Rate Measurement seperti biasa.
 *
 * <p>Paket pengukurannya disusun {@link HeartRateMeasurement} sesuai
 * spesifikasi, lengkap dengan RR-Interval - banyak aplikasi memakainya untuk
 * menghitung HRV, dan tanpa itu perangkat langsung terlihat berbeda dari
 * strap sungguhan.
 *
 * <p><b>Batasan nyata yang perlu diketahui:</b> stack Bluetooth Android
 * umumnya tidak memantulkan siaran ke dirinya sendiri. Aplikasi yang berjalan
 * di HP yang sama biasanya <b>tidak</b> akan menemukan peripheral ini. Untuk
 * memakainya, jalankan SimTrack Lab di satu HP dan aplikasi yang diuji di HP
 * kedua. Selain itu tidak semua chipset mendukung mode peripheral - kalau
 * {@code isMultipleAdvertisementSupported()} bernilai false, kemungkinan besar
 * perangkat itu memang tidak bisa.
 */
public class HeartRateGattServer {

    public static final UUID SERVICE_HEART_RATE =
            UUID.fromString("0000180D-0000-1000-8000-00805f9b34fb");
    public static final UUID CHAR_HEART_RATE_MEASUREMENT =
            UUID.fromString("00002A37-0000-1000-8000-00805f9b34fb");
    public static final UUID CHAR_BODY_SENSOR_LOCATION =
            UUID.fromString("00002A38-0000-1000-8000-00805f9b34fb");
    public static final UUID DESC_CCCD =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public static final UUID SERVICE_DEVICE_INFO =
            UUID.fromString("0000180A-0000-1000-8000-00805f9b34fb");
    public static final UUID CHAR_MANUFACTURER =
            UUID.fromString("00002A29-0000-1000-8000-00805f9b34fb");

    /** 0x01 = Chest, sesuai enumerasi Body Sensor Location. */
    private static final byte BODY_SENSOR_CHEST = 0x01;

    private BluetoothGattServer gattServer;
    private BluetoothGattCharacteristic hrChar;
    private BluetoothLeAdvertiser advertiser;
    private AdvertiseCallback advertiseCallback;

    private final CopyOnWriteArrayList<BluetoothDevice> subscribers = new CopyOnWriteArrayList<>();
    private boolean running;
    private String lastError = "";
    private int notifyCount;
    private int lastBpm;

    public boolean isRunning() { return running; }
    public String getLastError() { return lastError; }
    public int getSubscriberCount() { return subscribers.size(); }
    public int getNotifyCount() { return notifyCount; }
    public int getLastBpm() { return lastBpm; }

    // ------------------------------------------------------------------ start

    @SuppressLint("MissingPermission")
    public synchronized boolean start(Context ctx) {
        stop();
        lastError = "";
        notifyCount = 0;

        BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                .getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm == null) { lastError = "BluetoothManager tidak tersedia."; return false; }

        BluetoothAdapter adapter = bm.getAdapter();
        if (adapter == null) { lastError = "Perangkat tidak punya Bluetooth."; return false; }
        if (!adapter.isEnabled()) { lastError = "Bluetooth mati. Nyalakan dulu."; return false; }
        if (!adapter.isMultipleAdvertisementSupported()) {
            lastError = "Chipset ini tidak mendukung mode peripheral BLE.";
            return false;
        }

        try {
            gattServer = bm.openGattServer(ctx.getApplicationContext(), serverCallback);
        } catch (SecurityException e) {
            lastError = "Izin BLUETOOTH_CONNECT belum diberikan.";
            return false;
        }
        if (gattServer == null) { lastError = "Gagal membuka GATT server."; return false; }

        if (!addServices()) return false;
        if (!startAdvertising(adapter)) return false;

        running = true;
        return true;
    }

    @SuppressLint("MissingPermission")
    private boolean addServices() {
        try {
            BluetoothGattService hrs = new BluetoothGattService(
                    SERVICE_HEART_RATE, BluetoothGattService.SERVICE_TYPE_PRIMARY);

            hrChar = new BluetoothGattCharacteristic(
                    CHAR_HEART_RATE_MEASUREMENT,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    0);   // notify saja: tidak boleh readable menurut spesifikasi
            BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(
                    DESC_CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ
                            | BluetoothGattDescriptor.PERMISSION_WRITE);
            cccd.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
            hrChar.addDescriptor(cccd);
            hrs.addCharacteristic(hrChar);

            BluetoothGattCharacteristic bsl = new BluetoothGattCharacteristic(
                    CHAR_BODY_SENSOR_LOCATION,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ);
            bsl.setValue(new byte[]{BODY_SENSOR_CHEST});
            hrs.addCharacteristic(bsl);

            gattServer.addService(hrs);

            BluetoothGattService dis = new BluetoothGattService(
                    SERVICE_DEVICE_INFO, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            BluetoothGattCharacteristic man = new BluetoothGattCharacteristic(
                    CHAR_MANUFACTURER,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ);
            // Sengaja jujur: nama pabrikan menyebut ini simulator.
            man.setValue("SimTrack Lab (synthetic)".getBytes());
            dis.addCharacteristic(man);
            gattServer.addService(dis);
            return true;
        } catch (SecurityException e) {
            lastError = "Izin BLUETOOTH_CONNECT belum diberikan.";
            return false;
        } catch (Exception e) {
            lastError = "Gagal menyiapkan layanan GATT: " + e.getMessage();
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private boolean startAdvertising(BluetoothAdapter adapter) {
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) { lastError = "LE Advertiser tidak tersedia."; return false; }

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .setTimeout(0)
                .build();

        // Nama perangkat sengaja tidak dimasukkan ke paket iklan utama:
        // ruangnya hanya 31 byte dan UUID layanan lebih penting supaya
        // aplikasi kebugaran bisa memfilternya.
        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(true)
                .addServiceUuid(new ParcelUuid(SERVICE_HEART_RATE))
                .build();
        AdvertiseData scanResponse = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build();

        advertiseCallback = new AdvertiseCallback() {
            @Override public void onStartFailure(int errorCode) {
                lastError = "Gagal menyiarkan (kode " + errorCode + ").";
                running = false;
            }
        };
        try {
            advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback);
            return true;
        } catch (SecurityException e) {
            lastError = "Izin BLUETOOTH_ADVERTISE belum diberikan.";
            return false;
        }
    }

    // ------------------------------------------------------------------- push

    /** Kirim nilai BPM terbaru ke semua pelanggan. */
    @SuppressLint("MissingPermission")
    public synchronized void setBpm(int bpm) {
        lastBpm = bpm;
        if (!running || gattServer == null || hrChar == null || subscribers.isEmpty()) return;

        byte[] value = HeartRateMeasurement.encode(bpm);
        for (BluetoothDevice d : subscribers) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gattServer.notifyCharacteristicChanged(d, hrChar, false, value);
                } else {
                    hrChar.setValue(value);
                    //noinspection deprecation
                    gattServer.notifyCharacteristicChanged(d, hrChar, false);
                }
            } catch (SecurityException e) {
                lastError = "Izin Bluetooth dicabut saat berjalan.";
                running = false;
                return;
            } catch (Exception e) {
                lastError = "Notifikasi gagal: " + e.getMessage();
            }
        }
        notifyCount++;
    }

    // --------------------------------------------------------------- callback

    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                subscribers.remove(device);
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                                             BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded,
                                             int offset, byte[] value) {
            if (DESC_CCCD.equals(descriptor.getUuid())) {
                boolean enable = value != null && value.length > 0 && (value[0] & 0x01) != 0;
                if (enable) {
                    if (!subscribers.contains(device)) subscribers.add(device);
                } else {
                    subscribers.remove(device);
                }
            }
            if (responseNeeded) {
                try {
                    gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS,
                            offset, value);
                } catch (SecurityException ignored) { }
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset,
                                            BluetoothGattDescriptor descriptor) {
            byte[] v = subscribers.contains(device)
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
            try {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, v);
            } catch (SecurityException ignored) { }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset,
                                                BluetoothGattCharacteristic characteristic) {
            byte[] v = characteristic.getValue();
            if (v == null) v = new byte[0];
            if (offset > v.length) {
                try {
                    gattServer.sendResponse(device, requestId,
                            BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
                } catch (SecurityException ignored) { }
                return;
            }
            byte[] slice = new byte[v.length - offset];
            System.arraycopy(v, offset, slice, 0, slice.length);
            try {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS,
                        offset, slice);
            } catch (SecurityException ignored) { }
        }
    };

    // ------------------------------------------------------------------- stop

    @SuppressLint("MissingPermission")
    public synchronized void stop() {
        try {
            if (advertiser != null && advertiseCallback != null) {
                advertiser.stopAdvertising(advertiseCallback);
            }
        } catch (Exception ignored) { }
        try {
            if (gattServer != null) {
                gattServer.clearServices();
                gattServer.close();
            }
        } catch (Exception ignored) { }
        advertiser = null;
        advertiseCallback = null;
        gattServer = null;
        hrChar = null;
        subscribers.clear();
        running = false;
    }

    /** Daftar alamat pelanggan, untuk ditampilkan di layar diagnostik. */
    public List<String> subscriberAddresses() {
        List<String> out = new ArrayList<>();
        for (BluetoothDevice d : subscribers) {
            try { out.add(d.getAddress()); } catch (Exception ignored) { }
        }
        return out;
    }
}
