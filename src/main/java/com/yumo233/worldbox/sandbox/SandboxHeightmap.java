package com.yumo233.worldbox.sandbox;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 沙盘高度图：整块棋盘每一列的地表高度 + 色号，服务端算好、压一次、发给客户端。
 *
 * <p>本类是纯 Java（只用到 {@code java.util.zip}），服务端生成和客户端解包走的是同一份代码，
 * 保证两边对同一份字节流的理解完全一致。</p>
 *
 * <p><b>高度</b>是「这一列最高的固体方块 y」，不含树、草、水（水不是固体）；
 * 网格把顶点放在 {@code 高度 + 1}，也就是那一格方块的顶面。</p>
 *
 * <p><b>编码格式</b>（全部大端，压之前）：</p>
 * <pre>
 * int  magic      'WBM1'
 * short version   2
 * int  size       棋盘边长
 * int  seaLevel   海平面
 * short[size*size] 高度，行优先；每行第 0 格存原值，其余存「减左边一格」的差值（好压）
 * byte[size*size]  色号（{@link TerrainPalette}）
 * byte[size*size]  地表覆盖 id（{@link com.yumo233.worldbox.far.VoxelSurfaceOverride}；版本 2 起才有）
 * </pre>
 *
 * <p>版本 1 没有最后那段覆盖 id：解码版本 1 的旧字节流时整段按 {@code NONE} 补齐，所以旧存档/旧包
 * 照样能读，只是没有覆盖色（远景按原调色板画）。</p>
 *
 * <p>最后用 {@link Deflater} 整块压一次。差值编码只是为了压缩率高一点，
 * 解码时顺手累加回去，格式上不算多一层。</p>
 */
public final class SandboxHeightmap {
    /** 魔数 {@code 'WBM1'}。 */
    public static final int MAGIC = 0x57424D31;
    /** 当前格式版本（2 = 加了地表覆盖 id 段）。 */
    public static final short VERSION = 3;
    /** 版本 2：高度 + 色号 + 地表覆盖 id，没有群系 tint 段。 */
    public static final short VERSION_2 = 2;
    /** 版本 1：只有高度 + 色号，没有覆盖 id 段。 */
    public static final short VERSION_1 = 1;
    /** 压缩前头部字节数。 */
    public static final int HEADER_BYTES = 4 + 2 + 4 + 4;

    private final int size;
    private final int seaLevel;
    private final short[] topSolid;
    private final byte[] colors;
    private final byte[] surfaceOverride;
    /** 群系 tint 调色板（0xRRGGBB）：每格只存一个字节下标；旧图没有这两组。 */
    private final int[] biomeGrass;
    private final int[] biomeFoliage;
    private final byte[] biomeIndex;

    public SandboxHeightmap(int size, int seaLevel, short[] topSolid, byte[] colors) {
        this(size, seaLevel, topSolid, colors, null);
    }

    public SandboxHeightmap(int size, int seaLevel, short[] topSolid, byte[] colors, byte[] surfaceOverride) {
        this(size, seaLevel, topSolid, colors, surfaceOverride, null, null, null);
    }

    public SandboxHeightmap(int size, int seaLevel, short[] topSolid, byte[] colors, byte[] surfaceOverride,
                            byte[] biomeIndex, int[] biomeGrass, int[] biomeFoliage) {
        if (size <= 0) {
            throw new IllegalArgumentException("size 必须为正：" + size);
        }
        int cells = size * size;
        if (topSolid.length != cells || colors.length != cells) {
            throw new IllegalArgumentException("数组长度不对：期望 " + cells
                    + "，高度 " + topSolid.length + "，色号 " + colors.length);
        }
        if (surfaceOverride != null && surfaceOverride.length != cells) {
            throw new IllegalArgumentException("覆盖 id 数组长度不对：期望 " + cells
                    + "，实际 " + surfaceOverride.length);
        }
        boolean hasTint = biomeIndex != null || biomeGrass != null || biomeFoliage != null;
        if (hasTint) {
            if (surfaceOverride == null) {
                // 版本 3 的字节流固定带覆盖段：没设过就补一段全 0（NONE）。
                surfaceOverride = new byte[cells];
            }
            if (biomeIndex == null || biomeGrass == null || biomeFoliage == null
                    || biomeIndex.length != cells || biomeGrass.length == 0 || biomeGrass.length != biomeFoliage.length
                    || biomeGrass.length > 256) {
                throw new IllegalArgumentException("群系 tint 数组不合法");
            }
            for (int i = 0; i < cells; i++) {
                if ((biomeIndex[i] & 0xFF) >= biomeGrass.length) {
                    throw new IllegalArgumentException("群系下标越界：" + (biomeIndex[i] & 0xFF));
                }
            }
        }
        this.size = size;
        this.seaLevel = seaLevel;
        this.topSolid = topSolid;
        this.colors = colors;
        this.surfaceOverride = surfaceOverride;
        this.biomeIndex = biomeIndex;
        this.biomeGrass = biomeGrass;
        this.biomeFoliage = biomeFoliage;
    }

    public int size() {
        return this.size;
    }

    public int seaLevel() {
        return this.seaLevel;
    }

    public int cellCount() {
        return this.size * this.size;
    }

    /** 这一列最高固体方块的 y。 */
    public int topSolidAt(int x, int z) {
        return this.topSolid[z * this.size + x];
    }

    /** 这一列地表的 y（最高固体方块的上表面，等于 {@link #topSolidAt} + 1）。 */
    public int surfaceY(int x, int z) {
        return this.topSolidAt(x, z) + 1;
    }

    /** 这一列的色号，见 {@link TerrainPalette}。 */
    public int colorAt(int x, int z) {
        return this.colors[z * this.size + x] & 0xFF;
    }

    /**
     * 这一列地表的覆盖 id（{@link com.yumo233.worldbox.far.VoxelSurfaceOverride}）。
     *
     * <p>没有覆盖段（版本 1 的旧图，或没设过）时恒返回 {@code 0}（NONE）。</p>
     */
    public int overrideAt(int x, int z) {
        if (this.surfaceOverride == null) {
            return 0;
        }
        return this.surfaceOverride[z * this.size + x] & 0xFF;
    }

    /** 这份图带不带覆盖 id 段（版本 2 起有）。 */
    public boolean hasSurfaceOverride() {
        return this.surfaceOverride != null;
    }

    /** 这份图带不带群系 tint 段（版本 3 起有）。 */
    public boolean hasBiomeTint() {
        return this.biomeIndex != null;
    }

    /** 这一列的群系调色板下标；没有 tint 段时返回 -1。 */
    public int biomeIndexAt(int x, int z) {
        if (this.biomeIndex == null) {
            return -1;
        }
        return this.biomeIndex[z * this.size + x] & 0xFF;
    }

    /** 这一列所在群系的草色 tint（0xRRGGBB）；没有 tint 段时返回 0。 */
    public int biomeGrassAt(int x, int z) {
        int index = biomeIndexAt(x, z);
        return index < 0 ? 0 : this.biomeGrass[index];
    }

    /** 这一列所在群系的叶色 tint（0xRRGGBB）；没有 tint 段时返回 0。 */
    public int biomeFoliageAt(int x, int z) {
        int index = biomeIndexAt(x, z);
        return index < 0 ? 0 : this.biomeFoliage[index];
    }

    /** 群系 tint 调色板条目数；没有 tint 段时为 0。 */
    public int biomePaletteSize() {
        return this.biomeGrass == null ? 0 : this.biomeGrass.length;
    }

    /** 群系下标数组的拷贝；没有 tint 段时为 null。 */
    public byte[] copyBiomeIndex() {
        return this.biomeIndex == null ? null : this.biomeIndex.clone();
    }

    /** 群系草色调色板的拷贝；没有 tint 段时为 null。 */
    public int[] copyBiomeGrass() {
        return this.biomeGrass == null ? null : this.biomeGrass.clone();
    }

    /** 群系叶色调色板的拷贝；没有 tint 段时为 null。 */
    public int[] copyBiomeFoliage() {
        return this.biomeFoliage == null ? null : this.biomeFoliage.clone();
    }

    /** 换一份群系 tint（高度/色号/覆盖 id 原样共享）。 */
    public SandboxHeightmap withBiomeTint(byte[] biomeIndex, int[] biomeGrass, int[] biomeFoliage) {
        return new SandboxHeightmap(this.size, this.seaLevel, this.topSolid, this.colors, this.surfaceOverride,
                biomeIndex, biomeGrass, biomeFoliage);
    }

    /** 复制各段，让整图编码可以脱离原图工作数组的锁。 */
    public SandboxHeightmap snapshot() {
        return new SandboxHeightmap(size, seaLevel, topSolid.clone(), colors.clone(),
                surfaceOverride == null ? null : surfaceOverride.clone(),
                copyBiomeIndex(), copyBiomeGrass(), copyBiomeFoliage());
    }

    /** 压缩前有多少字节（头部 + 每格 3 字节，版本 2 再加每格 1 字节覆盖 id）。G12 报数用。 */
    public int rawByteSize() {
        int perCell = this.surfaceOverride == null ? 3 : 4;
        int bytes = HEADER_BYTES + this.cellCount() * perCell;
        if (this.biomeIndex != null) {
            bytes += 2 + this.biomeGrass.length * 6 + this.biomeIndex.length;
        }
        return bytes;
    }

    /** 整块压一次。返回的字节流可以直接塞进网络包或落盘。 */
    public byte[] encode() {
        byte[] raw = new byte[this.rawByteSize()];
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        buffer.putInt(MAGIC);
        // 有群系 tint 写版本 3，有覆盖段写版本 2，都没有写版本 1（旧图字节流保持不变）。
        buffer.putShort(this.biomeIndex != null ? VERSION
                : this.surfaceOverride == null ? VERSION_1 : VERSION_2);
        buffer.putInt(this.size);
        buffer.putInt(this.seaLevel);
        int row = this.size;
        for (int i = 0; i < this.topSolid.length; i++) {
            short value = this.topSolid[i];
            // 行首存原值，其余存与左边一格的差值：地形是连续的，差值几乎都在 ±3 以内。
            short delta = (i % row == 0) ? value : (short) (value - this.topSolid[i - 1]);
            buffer.putShort(delta);
        }
        buffer.put(this.colors, 0, this.colors.length);
        if (this.surfaceOverride != null) {
            buffer.put(this.surfaceOverride, 0, this.surfaceOverride.length);
        }
        if (this.biomeIndex != null) {
            buffer.putShort((short) this.biomeGrass.length);
            for (int i = 0; i < this.biomeGrass.length; i++) {
                int grass = this.biomeGrass[i];
                int foliage = this.biomeFoliage[i];
                buffer.put((byte) (grass >> 16));
                buffer.put((byte) (grass >> 8));
                buffer.put((byte) grass);
                buffer.put((byte) (foliage >> 16));
                buffer.put((byte) (foliage >> 8));
                buffer.put((byte) foliage);
            }
            buffer.put(this.biomeIndex, 0, this.biomeIndex.length);
        }

        // 等级 6（默认）而不是 9：1024² 的盘压缩后本来就只有两百多 KB，离 1 MB 预算很远，
        // 而 9 级在这份数据上要花十倍时间（实测 3 MB 输入 2000 ms vs 200 ms），
        // 发包是在 /worldbox enter 的服务端主线程上做的，不值得为几十 KB 让玩家多等两秒。
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 4 + 64);
            byte[] chunk = new byte[256 * 1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(chunk);
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /** {@link #encode()} 的逆运算。 */
    public static SandboxHeightmap decode(byte[] compressed) {
        byte[] raw;
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, compressed.length * 6));
            byte[] chunk = new byte[64 * 1024];
            while (!inflater.finished()) {
                int n = inflater.inflate(chunk);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                out.write(chunk, 0, n);
            }
            raw = out.toByteArray();
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("高度图解压失败：" + e.getMessage(), e);
        } finally {
            inflater.end();
        }

        if (raw.length < HEADER_BYTES) {
            throw new IllegalArgumentException("高度图太短：" + raw.length + " 字节");
        }
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        int magic = buffer.getInt();
        if (magic != MAGIC) {
            throw new IllegalArgumentException("高度图魔数不对：" + Integer.toHexString(magic));
        }
        short version = buffer.getShort();
        if (version != VERSION && version != VERSION_2 && version != VERSION_1) {
            throw new IllegalArgumentException("高度图版本不认识：" + version);
        }
        int size = buffer.getInt();
        int seaLevel = buffer.getInt();
        int cells = size * size;
        boolean hasOverride = version >= VERSION_2;
        boolean hasTint = version >= VERSION;
        int baseBytes = HEADER_BYTES + cells * (hasOverride ? 4 : 3);
        int paletteCount = 0;
        if (size > 0 && hasTint && raw.length >= baseBytes + 2) {
            paletteCount = ((raw[baseBytes] & 0xFF) << 8) | (raw[baseBytes + 1] & 0xFF);
        }
        int expected = baseBytes + (hasTint ? 2 + paletteCount * 6 + cells : 0);
        if (size <= 0 || (hasTint && (paletteCount < 1 || paletteCount > 256)) || raw.length != expected) {
            throw new IllegalArgumentException("高度图长度对不上：size=" + size + "，长度 " + raw.length);
        }

        short[] topSolid = new short[cells];
        for (int i = 0; i < cells; i++) {
            short delta = buffer.getShort();
            topSolid[i] = (i % size == 0) ? delta : (short) (topSolid[i - 1] + delta);
        }
        byte[] colors = new byte[cells];
        buffer.get(colors, 0, cells);
        byte[] surfaceOverride = null;
        if (hasOverride) {
            surfaceOverride = new byte[cells];
            buffer.get(surfaceOverride, 0, cells);
        }
        int[] biomeGrass = null;
        int[] biomeFoliage = null;
        byte[] biomeIndex = null;
        if (hasTint) {
            int count = buffer.getShort() & 0xFFFF;
            if (count != paletteCount) {
                throw new IllegalArgumentException("群系调色板条目数对不上：" + count);
            }
            biomeGrass = new int[count];
            biomeFoliage = new int[count];
            for (int i = 0; i < count; i++) {
                biomeGrass[i] = ((buffer.get() & 0xFF) << 16) | ((buffer.get() & 0xFF) << 8) | (buffer.get() & 0xFF);
                biomeFoliage[i] = ((buffer.get() & 0xFF) << 16) | ((buffer.get() & 0xFF) << 8) | (buffer.get() & 0xFF);
            }
            biomeIndex = new byte[cells];
            buffer.get(biomeIndex, 0, cells);
        }
        return new SandboxHeightmap(size, seaLevel, topSolid, colors, surfaceOverride, biomeIndex,
                biomeGrass, biomeFoliage);
    }
}
