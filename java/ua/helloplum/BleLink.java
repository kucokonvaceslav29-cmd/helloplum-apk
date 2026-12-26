package ua.helloplum;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** Зв'язок із годинником. Події віддає рядками: STATE, READY, RX, BX, FAIL. */
final class BleLink {
    private static final UUID SHORT = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID TX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID RX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID BULK = UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7");
    private static final UUID BTX = UUID.fromString("de5bf72a-d711-4e47-af26-65e3012a5dc7");
    private static final UUID BRX = UUID.fromString("de5bf729-d711-4e47-af26-65e3012a5dc7");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final UUID INFO = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");
    private static final UUID FIRMWARE = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb");

    private record Part(BluetoothGattCharacteristic target, byte[] data) {}

    private final Context context;
    private final Consumer<String> say;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Part> queue = new ArrayDeque<>();
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic tx, rx, btx, brx;
    private ScanCallback scan;
    private volatile boolean ready;
    private volatile long lastBulk = -10_000;
    private boolean sending, quiet, auto;
    private int usedType = -1;
    private int session, attempts, chunk;
    private String firmware = "";

    BleLink(Context context, Consumer<String> say) { this.context = context; this.say = say; }

    boolean ready() { return ready; }
    boolean busy() { return ready || scan != null || gatt != null || attempts > 0; }
    long lastBulk() { return lastBulk; }
    String address() { return device.getAddress(); }
    int addressType() { return Build.VERSION.SDK_INT >= 35 ? device.getAddressType() : usedType; }
    String readyLine() { String n = device.getName(); return "READY " + (n == null ? "C_Hello plum" : n) + "|" + firmware; }

    private BluetoothManager prepare() {
        close();
        BluetoothManager m = context.getSystemService(BluetoothManager.class);
        adapter = m == null ? null : m.getAdapter();
        return adapter != null && adapter.isEnabled() ? m : null;
    }

    void open() {
        BluetoothManager m = prepare();
        quiet = auto = false;
        usedType = -1;
        if (m == null) { fail("radio"); return; }
        say.accept("STATE scan");
        for (BluetoothDevice d : m.getConnectedDevices(BluetoothProfile.GATT)) if (isWatch(d.getName())) { connect(d); return; }
        BluetoothLeScanner s = adapter.getBluetoothLeScanner();
        if (s == null) { fail("radio"); return; }
        int id = session;
        scan = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                if (!isWatch(r.getScanRecord() == null ? null : r.getScanRecord().getDeviceName()) && !isWatch(r.getDevice().getName())) return;
                main.post(() -> { if (id == session && scan != null) { stopScan(); connect(r.getDevice()); } });
            }
            @Override public void onScanFailed(int code) { main.post(() -> { if (id == session) fail("radio"); }); }
        };
        s.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan);
        main.postDelayed(() -> { if (id == session && scan != null) fail("notfound"); }, 75_000);
    }

    /**
     * Підключається до відомого годинника без сканування. wait = false — швидка спроба до 15 секунд;
     * wait = true — система сама з'єднає, щойно годинник опиниться поруч: повільніше, зате ощадно.
     */
    void openQuiet(String address, int type, boolean wait) {
        if (prepare() == null) return; // увімкнення Bluetooth розбудить Hub
        quiet = true;
        auto = wait;
        usedType = type;
        connect(type == BluetoothDevice.ADDRESS_TYPE_PUBLIC || type == BluetoothDevice.ADDRESS_TYPE_RANDOM
            ? adapter.getRemoteLeDevice(address, type) : adapter.getRemoteDevice(address));
    }

    private static boolean isWatch(String n) { return n != null && n.toLowerCase(Locale.ROOT).contains("hello plum"); }

    private void stopScan() {
        BluetoothLeScanner s = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (scan != null && s != null) s.stopScan(scan);
        scan = null;
    }

    private void connect(BluetoothDevice d) {
        device = d;
        int id = session, n = ++attempts;
        if (n == 1 && !quiet) say.accept("STATE connect");
        gatt = d.connectGatt(context, auto, callback, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) { retry(); return; }
        if (!auto) watchdog(id, n);
    }
    private void watchdog(int id, int n) {
        main.postDelayed(() -> { if (id == session && n == attempts && !ready) retry(); }, 15_000);
    }
    private void retry() {
        if (quiet) { fail("quiet"); return; }
        release();
        if (attempts >= 4) { fail("connect"); return; }
        int id = session;
        main.postDelayed(() -> { if (id == session) connect(device); }, 1500);
    }

    private void release() {
        ready = false; sending = false; queue.clear();
        tx = rx = btx = brx = null;
        if (gatt != null) { gatt.disconnect(); gatt.close(); gatt = null; }
    }
    private void fail(String why) { close(); say.accept("FAIL " + why); }
    void close() { session++; attempts = 0; stopScan(); release(); }

    /** Викликається з потоку WebView. */
    boolean write(String line) {
        if (!ready || !line.matches("[0-9a-f]{32}|Bbc3[5-9]([0-9a-f]{2}){4,1100}")) return false;
        boolean bulk = line.startsWith("B");
        if (bulk) lastBulk = SystemClock.elapsedRealtime();
        byte[] data = HexFormat.of().parseHex(bulk ? line.substring(1) : line);
        main.post(() -> enqueue(bulk, data));
        return true;
    }
    void push(byte[] packet) { enqueue(false, packet); }

    private void enqueue(boolean bulk, byte[] data) {
        BluetoothGattCharacteristic to = bulk ? btx : tx;
        if (!ready || to == null) return;
        int size = bulk ? chunk : 20;
        for (int i = 0; i < data.length; i += size) queue.add(new Part(to, Arrays.copyOfRange(data, i, Math.min(data.length, i + size))));
        next();
    }
    private void next() {
        if (sending || gatt == null || queue.isEmpty()) return;
        Part p = queue.poll();
        sending = gatt.writeCharacteristic(p.target(), p.data(), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS;
        if (sending) return;
        queue.addFirst(p);
        int id = session;
        main.postDelayed(() -> { if (id == session) next(); }, 30);
    }

    private boolean listen(BluetoothGattCharacteristic c) {
        BluetoothGattDescriptor d = c == null ? null : c.getDescriptor(CCCD);
        return d != null && gatt.setCharacteristicNotification(c, true)
            && gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
    }
    private void readFirmware() {
        BluetoothGattService s = gatt.getService(INFO);
        BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(FIRMWARE);
        if (c == null || !gatt.readCharacteristic(c)) done("");
    }
    private void done(String fw) {
        if (ready) return;
        ready = true; firmware = fw;
        say.accept(readyLine());
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        private void on(BluetoothGatt g, Runnable r) { main.post(() -> { if (g == gatt) r.run(); }); }

        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            on(g, () -> {
                if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    chunk = 20;
                    if (auto) watchdog(session, attempts);
                    if (!g.requestMtu(247)) g.discoverServices();
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (ready) fail("lost"); else retry();
                }
            });
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            on(g, () -> {
                if (status == BluetoothGatt.GATT_SUCCESS) chunk = Math.max(20, Math.min(244, mtu - 3));
                if (tx == null) g.discoverServices();
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            on(g, () -> {
                BluetoothGattService s = g.getService(SHORT), b = g.getService(BULK);
                if (s == null) { retry(); return; }
                tx = s.getCharacteristic(TX); rx = s.getCharacteristic(RX);
                if (b != null) { btx = b.getCharacteristic(BTX); brx = b.getCharacteristic(BRX); }
                if (tx == null || !listen(rx)) retry();
            });
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            on(g, () -> {
                boolean first = RX.equals(d.getCharacteristic().getUuid());
                if (first && status != BluetoothGatt.GATT_SUCCESS) { retry(); return; }
                if (first && listen(brx)) return;
                readFirmware();
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v, int status) {
            on(g, () -> done(status == BluetoothGatt.GATT_SUCCESS ? new String(v, StandardCharsets.UTF_8).replaceAll("[^\\w.\\-]", "") : ""));
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) {
            String hex = HexFormat.of().formatHex(v);
            on(g, () -> say.accept((BRX.equals(c.getUuid()) ? "BX " : "RX ") + hex));
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            on(g, () -> { sending = false; next(); });
        }
    };
}
