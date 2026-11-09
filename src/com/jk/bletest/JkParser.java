package com.jk.bletest;

/**
 * 极空 JK BMS 0x02 帧解析器
 * 帧头 55 AA EB 90 + 类型 + 计数 + ... + CRC，固定 300 字节
 * 校验 = 前 299 字节累加和 & 0xFF
 */
public class JkParser {

    public static final int FRAME_LEN = 300;

    /** 03 帧设备信息 */
    public static class DeviceInfo {
        public boolean valid;
        public String model = "";
        public String hwVersion = "";
        public String swVersion = "";
        public String serial = "";
        public String btName = "";
        public String brand = "";
        public String prodDate = "";
        public String linkPassword = "";
        public String settingPassword = "";
        public String raw = "";
    }

    /** 扫描连续可打印 ASCII 段，返回 [start, len] */
    private static java.util.List<int[]> asciiRuns(byte[] f, int from, int to) {
        java.util.List<int[]> out = new java.util.ArrayList<int[]>();
        int start = -1;
        for (int i = from; i < to; i++) {
            int c = f[i] & 0xFF;
            boolean printable = c >= 0x20 && c < 0x7F;
            if (printable) {
                if (start < 0) start = i;
            } else {
                if (start >= 0) {
                    if (i - start >= 2) out.add(new int[]{start, i - start});
                    start = -1;
                }
            }
        }
        if (start >= 0 && to - start >= 2) out.add(new int[]{start, to - start});
        return out;
    }

    /** 从指定偏移读 ASCII（遇 0x00 截止） */
    private static String asciiAt(byte[] f, int off, int maxLen) {
        if (off < 0 || off >= f.length) return "";
        int end = off;
        int limit = Math.min(f.length, off + maxLen);
        while (end < limit && f[end] != 0) end++;
        if (end <= off) return "";
        try {
            return new String(f, off, end - off, "US-ASCII").trim();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 解析 03 帧设备信息。
     *
     * 字段偏移（实测 JK_BD4A24S4P 固件 15.24 对齐）：
     *   6   型号（16 字节字段）
     *   22  硬件版本
     *   30  软件版本
     *   46  保留
     *   62  连接密码   ← 之前用启发式误判成生产日期
     *   78  生产日期
     *   86  序列号
     *   118 设置密码   ← 同理
     *   134 品牌
     *
     * 固定偏移优先；若该位置不是"4~8 位纯数字"，再退回内容特征扫描。
     */
    public static DeviceInfo parseDeviceInfo(byte[] f) {
        DeviceInfo d = new DeviceInfo();
        if (f.length < 160 || (f[4] & 0xFF) != 0x03) return d;
        d.valid = true;
        d.raw = bytesToHex(f, 0, Math.min(f.length, FRAME_LEN));

        // ---- 固定偏移读取（主路径）----
        d.model      = asciiAt(f, 6, 16);
        String hw    = asciiAt(f, 22, 8);
        d.swVersion  = asciiAt(f, 30, 16);
        d.linkPassword    = asciiAt(f, 62, 16);
        String prodDate   = asciiAt(f, 78, 8);
        d.serial          = asciiAt(f, 86, 16);
        d.settingPassword = asciiAt(f, 118, 16);
        d.brand           = asciiAt(f, 134, 16);

        // ---- 校验/兜底：不符合预期就退回特征扫描 ----
        boolean linkOk = d.linkPassword.matches("\\d{4,10}");
        boolean setOk  = d.settingPassword.matches("\\d{4,10}");

        if (!linkOk || !setOk || d.model.length() == 0) {
            java.util.List<int[]> runs = asciiRuns(f, 6, Math.min(f.length - 2, 290));
            java.util.List<String> digitRuns = new java.util.ArrayList<String>();
            String scannedModel = "";
            String scannedBrand = "";
            String scannedVer = "";
            String scannedSn = "";

            for (int[] r : runs) {
                String s;
                try {
                    s = new String(f, r[0], r[1], "US-ASCII");
                } catch (Exception e) {
                    continue;
                }
                if (s.contains("BMS")) {
                    if (scannedBrand.length() == 0) scannedBrand = s;
                } else if (s.startsWith("JK") && scannedModel.length() == 0) {
                    scannedModel = s;
                } else if (s.matches("\\d{1,2}\\.\\d{1,2}")) {
                    if (scannedVer.length() == 0) scannedVer = s;
                } else if (s.matches("\\d{4,10}")) {
                    digitRuns.add(s);
                } else if (s.length() >= 10 && scannedSn.length() == 0) {
                    scannedSn = s;
                }
            }
            if (d.model.length() == 0) d.model = scannedModel;
            if (d.brand.length() == 0) d.brand = scannedBrand;
            if (d.swVersion.length() == 0 || !d.swVersion.matches("\\d+\\.\\d+")) {
                if (scannedVer.length() > 0) d.swVersion = scannedVer;
            }
            if (d.serial.length() == 0) d.serial = scannedSn;
            // 密码兜底：取前两个"纯数字且不是日期形态"的段
            if (!linkOk || !setOk) {
                java.util.List<String> pwds = new java.util.ArrayList<String>();
                for (String s : digitRuns) {
                    if (s.equals(prodDate)) continue;      // 排除生产日期
                    pwds.add(s);
                }
                if (!linkOk && pwds.size() >= 1) d.linkPassword = pwds.get(0);
                if (!setOk && pwds.size() >= 2) d.settingPassword = pwds.get(1);
            }
        }
        if (hw.length() > 0) d.hwVersion = hw;
        d.prodDate = prodDate;
        return d;
    }

    public static class Result {
        public boolean crcOk;
        public int frameType;
        public int counter;
        public int cellCount;
        public int seriesMode;      // 24 or 32
        public float[] cellV;       // 单体电压 V
        public float[] cellR;       // 单体内阻 Ohm
        public float packV;         // 总压 V
        public float currentA;      // 电流 A (正充负放)
        public float powerW;        // 功率 W
        public float remainAh;      // 剩余容量
        public float nominalAh;     // 标称容量
        public int soc;             // %
        public int soh;             // %
        public int cycles;          // 循环次数
        public float temp1, temp2, tempMos, temp3, temp4, temp5;
        public int alarms;          // 系统告警位图
        public float balanCurrent;  // 均衡电流
        public int balanAction;
        public boolean chargeMos, dischargeMos, prechargeMos, balancing, heating;
        public int runtimeSec;
        public int cellEnabledMask;
        public String raw;

        public String toDisplayString() {
            StringBuilder sb = new StringBuilder();
            sb.append("帧类型 0x").append(String.format("%02X", frameType))
              .append("  计数 ").append(counter)
              .append("  串数 ").append(cellCount).append(" 串")
              .append(cellCount != seriesMode ? "（" + seriesMode + "S 帧布局）" : "")
              .append("  CRC ").append(crcOk ? "OK" : "**BAD**").append("\n");

            sb.append("总压 ").append(fmt(packV, 3)).append(" V")
              .append("   电流 ").append(fmt(currentA, 3)).append(" A")
              .append("   功率 ").append(fmt(powerW, 1)).append(" W\n");
            sb.append("SOC ").append(soc).append(" %   SOH ").append(soh).append(" %")
              .append("   循环 ").append(cycles).append(" 次\n");
            sb.append("剩余 ").append(fmt(remainAh, 2)).append(" Ah")
              .append("   标称 ").append(fmt(nominalAh, 2)).append(" Ah\n");
            sb.append("温度: T1 ").append(fmt(temp1, 1)).append("  T2 ").append(fmt(temp2, 1))
              .append("  MOS ").append(fmt(tempMos, 1))
              .append("  T3 ").append(fmt(temp3, 1))
              .append("  T4 ").append(fmt(temp4, 1))
              .append("  T5 ").append(fmt(temp5, 1)).append(" °C\n");
            sb.append("MOS: 充电=").append(chargeMos ? "ON" : "OFF")
              .append("  放电=").append(dischargeMos ? "ON" : "OFF")
              .append("  预充=").append(prechargeMos ? "ON" : "OFF")
              .append("  均衡=").append(balancing ? "ON" : "OFF")
              .append("  加热=").append(heating ? "ON" : "OFF").append("\n");
            sb.append("均衡电流 ").append(fmt(balanCurrent, 3)).append(" A")
              .append("  动作 ").append(balanAction).append("\n");
            sb.append("告警 0x").append(String.format("%04X", alarms))
              .append("  ").append(alarmText(alarms)).append("\n");
            sb.append("运行 ").append(runtimeSec).append(" s")
              .append("   使能位图 0x").append(String.format("%08X", cellEnabledMask)).append("\n");

            if (cellV != null) {
                sb.append("── 单体电压 ──\n");
                float mn = 999, mx = 0;
                for (int i = 0; i < cellV.length; i++) {
                    if (cellV[i] <= 0) continue;
                    mn = Math.min(mn, cellV[i]);
                    mx = Math.max(mx, cellV[i]);
                }
                for (int i = 0; i < cellV.length; i++) {
                    sb.append(String.format("  C%02d %s V", i + 1, fmt(cellV[i], 3)));
                    if (i % 4 == 3) sb.append("\n");
                }
                if (cellV.length % 4 != 0) sb.append("\n");
                if (mx > 0) {
                    sb.append("  最低 ").append(fmt(mn, 3))
                      .append("  最高 ").append(fmt(mx, 3))
                      .append("  压差 ").append(fmt(mx - mn, 3)).append(" V\n");
                }
                sb.append("── 单体内阻 ──\n");
                for (int i = 0; i < cellR.length; i++) {
                    sb.append(String.format("  R%02d %s Ω", i + 1, fmt(cellR[i], 3)));
                    if (i % 4 == 3) sb.append("\n");
                }
                if (cellR.length % 4 != 0) sb.append("\n");
            }
            return sb.toString();
        }
    }

    static String fmt(float v, int d) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return "-";
        return String.format("%." + d + "f", v);
    }

    static String alarmText(int a) {
        if (a == 0) return "正常";
        StringBuilder sb = new StringBuilder();
        String[] names = {
            "充电过温", "充电低温", "协处理器通信错误", "单体欠压",
            "电池组欠压", "放电过流", "放电短路", "放电过温",
            "线阻异常", "MOS过温", "串数与设置不符", "电流传感器异常",
            "单体过压", "电池组过压", "充电过流保护", "充电短路"
        };
        for (int i = 0; i < 16; i++) {
            if ((a & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(names[i]);
            }
        }
        return sb.toString();
    }

    public static int u8(byte[] b, int i) { return b[i] & 0xFF; }
    public static int u16le(byte[] b, int i) { return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8); }
    public static int s16le(byte[] b, int i) { return (short) u16le(b, i); }
    public static long u32le(byte[] b, int i) {
        return ((long) (b[i] & 0xFF))
             | ((long) (b[i + 1] & 0xFF) << 8)
             | ((long) (b[i + 2] & 0xFF) << 16)
             | ((long) (b[i + 3] & 0xFF) << 24);
    }
    public static int s32le(byte[] b, int i) { return (int) u32le(b, i); }

    public static boolean checkCrc(byte[] f) {
        if (f.length < FRAME_LEN) return false;
        int sum = 0;
        for (int i = 0; i < FRAME_LEN - 1; i++) sum = (sum + (f[i] & 0xFF)) & 0xFF;
        return sum == (f[FRAME_LEN - 1] & 0xFF);
    }

    public static boolean isHeader(byte[] f, int off) {
        return f.length >= off + 4
            && (f[off] & 0xFF) == 0x55 && (f[off + 1] & 0xFF) == 0xAA
            && (f[off + 2] & 0xFF) == 0xEB && (f[off + 3] & 0xFF) == 0x90;
    }

    /** 自动判断 24S / 32S：比较 54 和 70 处位图的 popcount 与非零单体数 */
    public static int detectCells(byte[] f) {
        if (f.length < 80) return 24;
        int m24 = (int) u32le(f, 54);
        int m32 = (int) u32le(f, 70);
        int p24 = Integer.bitCount(m24);
        int p32 = Integer.bitCount(m32);
        int nz = 0;
        for (int i = 0; i < 32; i++) {
            if (i * 2 + 7 < f.length && u16le(f, 6 + i * 2) != 0) nz++;
        }
        if (p32 > 0 && Math.abs(p32 - nz) <= Math.abs(p24 - nz)) return 32;
        return 24;
    }

    public static Result parse(byte[] f) {
        Result r = new Result();
        if (f.length < FRAME_LEN) return null;
        r.raw = bytesToHex(f, 0, Math.min(f.length, FRAME_LEN));
        r.crcOk = checkCrc(f);
        r.frameType = u8(f, 4);
        r.counter = u8(f, 5);
        if (r.frameType != 0x02) return r;   // 只解析 02 实时数据帧

        int series = detectCells(f);
        r.seriesMode = series;
        int off1 = (series == 32) ? 16 : 0;
        int off2 = (series == 32) ? 32 : 0;

        r.cellEnabledMask = (int) u32le(f, 54 + off1);
        r.cellCount = Integer.bitCount(r.cellEnabledMask);
        if (r.cellCount <= 0 || r.cellCount > 32) r.cellCount = series;

        r.cellV = new float[series];
        r.cellR = new float[series];
        for (int i = 0; i < series; i++) {
            int vo = 6 + i * 2;
            int ro = 64 + off1 + i * 2;
            r.cellV[i] = (vo + 1 < f.length) ? u16le(f, vo) * 0.001f : 0f;
            r.cellR[i] = (ro + 1 < f.length) ? u16le(f, ro) * 0.001f : 0f;
        }

        r.packV      = u32le(f, 118 + off2) * 0.001f;
        r.powerW     = u32le(f, 122 + off2) * 0.001f;
        r.currentA   = s32le(f, 126 + off2) * 0.001f;
        r.temp1      = s16le(f, 130 + off2) * 0.1f;
        r.temp2      = s16le(f, 132 + off2) * 0.1f;
        r.tempMos    = s16le(f, 134 + off2) * 0.1f;
        r.alarms     = ((f[136 + off2] & 0xFF) << 8) | (f[137 + off2] & 0xFF);   // 大端
        r.balanCurrent = s16le(f, 138 + off2) * 0.001f;
        r.balanAction  = u8(f, 140 + off2);
        r.soc        = u8(f, 141 + off2);
        r.remainAh   = u32le(f, 142 + off2) * 0.001f;
        r.nominalAh  = u32le(f, 146 + off2) * 0.001f;
        r.cycles     = (int) u32le(f, 150 + off2);
        r.soh        = u8(f, 158 + off2);
        r.runtimeSec = (int) u32le(f, 162 + off2);
        r.chargeMos      = u8(f, 166 + off2) != 0;
        r.dischargeMos   = u8(f, 167 + off2) != 0;
        r.prechargeMos   = u8(f, 168 + off2) != 0;
        r.balancing      = u8(f, 169 + off2) != 0;
        r.heating        = u8(f, 183 + off2) != 0;
        r.temp3 = s16le(f, 222 + off2) * 0.1f;
        r.temp4 = s16le(f, 224 + off2) * 0.1f;
        r.temp5 = s16le(f, 226 + off2) * 0.1f;
        return r;
    }

    public static String bytesToHex(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = off; i < off + len && i < b.length; i++) {
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    /** 构造 0x96 读数据命令：AA 55 90 EB 96 + 14×00 + 校验 */
    public static byte[] buildReadCommand() {
        return buildCommand(0x96, 0, 0);
    }

    /** 通用 20 字节命令：AA 55 90 EB + cmd + p1 + p2 + 15×00 + 校验 */
    public static byte[] buildCommand(int cmd, int p1, int p2) {
        byte[] c = new byte[20];
        c[0] = (byte) 0xAA;
        c[1] = 0x55;
        c[2] = (byte) 0x90;
        c[3] = (byte) 0xEB;
        c[4] = (byte) cmd;
        c[5] = (byte) p1;
        c[6] = (byte) p2;
        int sum = 0;
        for (int i = 0; i < 19; i++) sum = (sum + (c[i] & 0xFF)) & 0xFF;
        c[19] = (byte) sum;
        return c;
    }

    /** 带参数的 20 字节命令（params 依次填入 cmd 之后） */
    public static byte[] buildCommandEx(int cmd, int[] params) {
        byte[] c = new byte[20];
        c[0] = (byte) 0xAA;
        c[1] = 0x55;
        c[2] = (byte) 0x90;
        c[3] = (byte) 0xEB;
        c[4] = (byte) cmd;
        if (params != null) {
            for (int i = 0; i < params.length && 5 + i < 19; i++) {
                c[5 + i] = (byte) params[i];
            }
        }
        int sum = 0;
        for (int i = 0; i < 19; i++) sum = (sum + (c[i] & 0xFF)) & 0xFF;
        c[19] = (byte) sum;
        return c;
    }
}
