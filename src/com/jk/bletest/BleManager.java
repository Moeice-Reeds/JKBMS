package com.jk.bletest;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/** BLE 连接与协议收发（含 0x97 唤醒心跳 + 0x96 轮询 + 帧累积） */
public class BleManager {

    public interface Listener {
        void onBleLog(String tag, String msg);
        void onDeviceFound(ScanResult r);
        void onScanFinished(int count);
        void onConnected(String mac, String name);
        void onDisconnected(String reason);
        void onReady(int mtu);
        void onData(JkParser.Result r);
        void onDeviceInfo(JkParser.DeviceInfo info, byte[] raw);
    }

    private static final UUID UUID_SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CHAR    = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CCCD    = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final long POLL_MS = 1000L;
    private static final long SCAN_MS = 8000L;

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler poller = new Handler(Looper.getMainLooper());
    private final Listener listener;

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic ch;

    private volatile boolean scanning = false;
    private volatile boolean connected = false;
    private int mtu = 23;
    private int devCount = 0;
    private volatile long lastFrame02 = 0;

    private byte[] rxBuf = new byte[0];
    private String curMac = "";
    private String curName = "";

    private volatile long lastWakeMs = 0;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!connected) return;
            long now = System.currentTimeMillis();
            // 官方是事件驱动：收到握手包才发 0x96，之后板子主动推 02。
            // 这里改成「长时间没 02 才兜底请求」，每 3 秒最多一次，避免打断板子推送。
            if (now - lastFrame02 > 3000L && now - lastWakeMs > 3000L) {
                lastWakeMs = now;
                log("INIT", "3s 无实时数据，发 0x96 兜底请求");
                write(JkParser.buildReadCommand(), "TX");
            }
            poller.postDelayed(this, POLL_MS);
        }
    };

    public BleManager(Context ctx, Listener l) {
        this.ctx = ctx;
        this.listener = l;
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = (bm != null) ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
    }

    public BluetoothAdapter adapter() { return adapter; }
    public boolean isConnected() { return connected; }

    private void log(String tag, String msg) {
        Logger.i(tag, msg);
        listener.onBleLog(tag, msg);
    }

    // ==================== 扫描 ====================

    /** 判断是否极空保护板：名称含 JK / 广播含 FFE0 / 厂商数据 27 字节 */
    public static boolean isJkDevice(ScanResult r) {
        if (r == null || r.getDevice() == null) return false;
        try {
            String name = r.getDevice().getName();
            if (name != null && name.toUpperCase(Locale.US).contains("JK")) return true;
        } catch (Exception ignored) { }
        ScanRecord rec = r.getScanRecord();
        if (rec == null) return false;
        try {
            java.util.List<ParcelUuid> uuids = rec.getServiceUuids();
            if (uuids != null) {
                for (ParcelUuid p : uuids) {
                    String u = p.getUuid().toString().toLowerCase(Locale.US);
                    if (u.startsWith("0000ffe0") || u.startsWith("0000ffe1")) return true;
                }
            }
        } catch (Exception ignored) { }
        try {
            android.util.SparseArray<byte[]> mfr = rec.getManufacturerSpecificData();
            if (mfr != null) {
                for (int i = 0; i < mfr.size(); i++) {
                    byte[] d = mfr.valueAt(i);
                    if (d != null && d.length == 27) return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            if (!isJkDevice(result)) return;
            devCount++;
            listener.onDeviceFound(result);
        }
        @Override public void onBatchScanResults(java.util.List<ScanResult> results) {
            if (results == null) return;
            for (ScanResult r : results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r);
        }
        @Override public void onScanFailed(int errorCode) {
            log("SCAN", "扫描失败 code=" + errorCode);
            scanning = false;
            listener.onScanFinished(devCount);
        }
    };

    public void startScan() {
        if (adapter == null) { log("SCAN", "蓝牙适配器为空"); return; }
        if (!adapter.isEnabled()) { log("SCAN", "蓝牙未开启"); return; }
        try {
            if (scanner == null) scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) { log("SCAN", "LE 扫描器不可用"); return; }
            if (scanning) { try { scanner.stopScan(scanCb); } catch (Exception ignored) { } }
            devCount = 0;
            ScanSettings s = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            scanner.startScan(null, s, scanCb);
            scanning = true;
            log("SCAN", "开始扫描（只保留保护板）");
            ui.postDelayed(new Runnable() {
                @Override public void run() { stopScan(); }
            }, SCAN_MS);
        } catch (SecurityException e) {
            log("SCAN", "缺少蓝牙权限: " + e);
        }
    }

    public void stopScan() {
        try { if (scanner != null && scanning) scanner.stopScan(scanCb); } catch (Exception ignored) { }
        scanning = false;
        log("SCAN", "扫描结束，命中 " + devCount + " 个保护板");
        listener.onScanFinished(devCount);
    }

    // ==================== 连接 ====================

    public void connect(String mac) {
        if (adapter == null) return;
        disconnect();
        try {
            BluetoothDevice dev = adapter.getRemoteDevice(mac);
            String name = null;
            try { name = dev.getName(); } catch (Exception ignored) { }
            curMac = mac;
            curName = (name == null || name.trim().isEmpty()) ? mac : name;
            log("CONN", "连接 " + curName + " (" + mac + ")");
            gatt = dev.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        } catch (Exception e) {
            log("CONN", "连接异常 " + e);
        }
    }

    public void disconnect() {
        poller.removeCallbacksAndMessages(null);
        boolean was = connected;
        connected = false;
        try {
            if (gatt != null) { gatt.disconnect(); gatt.close(); }
        } catch (Exception ignored) { }
        gatt = null;
        ch = null;
        rxBuf = new byte[0];
        lastFrame02 = 0;
        if (was) listener.onDisconnected("主动断开");
    }

    private boolean write(byte[] cmd, String tag) {
        if (gatt == null || ch == null) return false;
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= 33) {
                ok = gatt.writeCharacteristic(ch, cmd,
                        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                        == BluetoothGatt.GATT_SUCCESS;
            } else {
                ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                ch.setValue(cmd);
                ok = gatt.writeCharacteristic(ch);
            }
            log(tag, (ok ? "发送 " : "发送失败 ") + JkParser.bytesToHex(cmd, 0, cmd.length));
            return ok;
        } catch (Exception e) {
            log(tag, "发送异常 " + e);
            return false;
        }
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("CONN", "state=" + newState + " status=" + status);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try { g.discoverServices(); } catch (Exception e) { log("CONN", "discover 异常 " + e); }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected = false;
                poller.removeCallbacksAndMessages(null);
                listener.onDisconnected("连接断开 (status=" + status + ")");
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("GATT", "服务发现失败 status=" + status);
                return;
            }
            BluetoothGattService svc = g.getService(UUID_SERVICE);
            if (svc == null) {
                for (BluetoothGattService s : g.getServices()) {
                    if (s.getCharacteristic(UUID_CHAR) != null) { svc = s; break; }
                }
            }
            if (svc == null) { log("GATT", "未找到 FFE0 服务"); return; }
            BluetoothGattCharacteristic c = svc.getCharacteristic(UUID_CHAR);
            if (c == null) { log("GATT", "未找到 FFE1 特征"); return; }
            ch = c;
            log("GATT", "已选中 FFE0/FFE1");

            try { g.setCharacteristicNotification(c, true); } catch (Exception ignored) { }

            BluetoothGattDescriptor desc = c.getDescriptor(UUID_CCCD);
            if (desc != null) {
                try {
                    desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    g.writeDescriptor(desc);
                } catch (Exception e) {
                    log("GATT", "CCCD 异常 " + e);
                    requestMtu();
                }
            } else {
                requestMtu();
            }
        }

        private void requestMtu() {
            connected = true;
            listener.onConnected(curMac, curName);
            try { gatt.requestMtu(247); } catch (Exception ignored) { }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (UUID_CCCD.equals(d.getUuid())) requestMtu();
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtuValue, int status) {
            mtu = mtuValue;
            log("MTU", "MTU = " + mtuValue);
            connected = true;
            listener.onConnected(curMac, curName);
            listener.onReady(mtu);
            // 关键：先发 0x97 唤醒心跳，板子才进入实时数据模式
            log("INIT", "发送 0x97 唤醒心跳");
            write(JkParser.buildCommand(0x97, 0, 0), "TX-INIT");
            poller.removeCallbacksAndMessages(null);
            poller.postDelayed(pollTask, 600);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v == null || v.length == 0) return;
            onChunk(v);
        }
    };

    // ==================== 收帧 ====================

    /** 板子的握手包（官方代码里硬编码的字符串） */
    private static final String HANDSHAKE =
            "AA5590EBC8010100000000000000000000000044";
    private volatile boolean handshakeDone = false;

    private void onChunk(byte[] chunk) {
        // 原始分片日志：短包更可能是控制/握手包，值得记录
        if (chunk.length < 120) {
            Logger.i("RX-RAW", chunk.length + "B "
                    + JkParser.bytesToHex(chunk, 0, Math.min(chunk.length, 60)));
        }

        byte[] n = new byte[rxBuf.length + chunk.length];
        System.arraycopy(rxBuf, 0, n, 0, rxBuf.length);
        System.arraycopy(chunk, 0, n, rxBuf.length, chunk.length);
        rxBuf = n;

        // 检查握手包：官方收到它才发 0x96，之后板子才推实时数据
        if (!handshakeDone && rxBuf.length >= 24) {
            String hex = JkParser.bytesToHex(rxBuf, 0, rxBuf.length);
            if (hex.contains(HANDSHAKE)) {
                handshakeDone = true;
                log("HANDSHAKE", "收到板子握手包 → 发送 0x96（照官方流程）");
                write(JkParser.buildReadCommand(), "TX-HS");
            }
        }

        int guard = 0;
        while (guard++ < 64) {
            int idx = findHeader(rxBuf);
            if (idx < 0) {
                if (rxBuf.length > 3) rxBuf = Arrays.copyOfRange(rxBuf, rxBuf.length - 3, rxBuf.length);
                return;
            }
            if (idx > 0) { rxBuf = Arrays.copyOfRange(rxBuf, idx, rxBuf.length); continue; }
            if (rxBuf.length < JkParser.FRAME_LEN) return;
            byte[] frame = Arrays.copyOfRange(rxBuf, 0, JkParser.FRAME_LEN);
            rxBuf = Arrays.copyOfRange(rxBuf, JkParser.FRAME_LEN, rxBuf.length);
            handle(frame);
        }
    }

    private static int findHeader(byte[] b) {
        for (int i = 0; i + 4 <= b.length; i++) {
            if ((b[i] & 0xFF) == 0x55 && (b[i + 1] & 0xFF) == 0xAA
                    && (b[i + 2] & 0xFF) == 0xEB && (b[i + 3] & 0xFF) == 0x90) return i;
        }
        return -1;
    }

    private volatile boolean raw03Logged = false;
    private volatile boolean raw02Logged = false;

    private void handle(byte[] frame) {
        int type = frame[4] & 0xFF;
        Logger.i("FRAME", "type=0x" + String.format("%02X", type)
                + " crc=" + (JkParser.checkCrc(frame) ? "OK" : "BAD"));

        if (type == 0x02) {
            lastFrame02 = System.currentTimeMillis();
            if (!raw02Logged) {           // 只记第一帧，避免日志爆掉
                raw02Logged = true;
                Logger.i("RAW02", JkParser.bytesToHex(frame, 0, frame.length));
            }
            final JkParser.Result r = JkParser.parse(frame);
            if (r != null) {
                Logger.i("DATA", String.format(Locale.US,
                        "packV=%.3f current=%.3f soc=%d soh=%d cells=%d series=%d remain=%.2f nominal=%.2f t1=%.1f t2=%.1f",
                        r.packV, r.currentA, r.soc, r.soh, r.cellCount, r.seriesMode,
                        r.remainAh, r.nominalAh, r.temp1, r.temp2));
                ui.post(new Runnable() {
                    @Override public void run() { listener.onData(r); }
                });
            }
        } else if (type == 0x03) {
            if (!raw03Logged) {           // 只记第一帧原始字节，用于校准字段偏移
                raw03Logged = true;
                Logger.i("RAW03", JkParser.bytesToHex(frame, 0, frame.length));
            }
            final JkParser.DeviceInfo info = JkParser.parseDeviceInfo(frame);
            if (info.valid) {
                Logger.i("INFO", "model=" + info.model + " ver=" + info.swVersion
                        + " sn=" + info.serial + " linkPwd=" + info.linkPassword
                        + " setPwd=" + info.settingPassword);
                ui.post(new Runnable() {
                    @Override public void run() { listener.onDeviceInfo(info, frame); }
                });
            }
        }
    }
}
