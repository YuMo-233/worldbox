package com.yumo233.worldbox.far;

/**
 * 客户端把高度图的分片拼回一整块字节。纯 Java，不碰 Minecraft 类型。
 *
 * <p>只保留<b>一次</b>传输：来了新的 transferId 就丢掉旧的残片，
 * 免得上一张图缺了一片永远等不齐、把内存占着。</p>
 */
public final class SandboxHeightmapAssembly {
    private int transferId = -1;
    private byte[][] parts;
    private boolean[] got;
    private int received;
    private int totalBytes;

    /**
     * 收一片。
     *
     * @return 收齐了返回拼好的整块字节；还差片返回 {@code null}
     */
    public byte[] accept(int transferId, int partIndex, int partCount, int totalBytes, byte[] data) {
        if (partCount <= 0 || partIndex < 0 || partIndex >= partCount || totalBytes < 0) {
            return null;
        }
        if (transferId != this.transferId) {
            this.transferId = transferId;
            this.parts = new byte[partCount][];
            this.got = new boolean[partCount];
            this.received = 0;
            this.totalBytes = totalBytes;
        }
        if (partIndex >= parts.length || partIndex >= got.length) {
            return null;
        }
        if (!got[partIndex]) {
            got[partIndex] = true;
            parts[partIndex] = data == null ? new byte[0] : data;
            received++;
        }
        if (received < parts.length) {
            return null;
        }
        int sum = 0;
        for (byte[] part : parts) {
            if (part != null) {
                sum += part.length;
            }
        }
        if (sum != this.totalBytes) {
            // 长度对不上：这张图不要了，下一张重来
            reset();
            return null;
        }
        byte[] whole = new byte[sum];
        int offset = 0;
        for (byte[] part : parts) {
            if (part != null) {
                System.arraycopy(part, 0, whole, offset, part.length);
                offset += part.length;
            }
        }
        reset();
        return whole;
    }

    /** 丢掉正在拼的这张。 */
    public void reset() {
        this.transferId = -1;
        this.parts = null;
        this.got = null;
        this.received = 0;
        this.totalBytes = 0;
    }

    /** 正在拼的这张已经收了几片。 */
    public int received() {
        return received;
    }

    /** 正在拼的这张一共几片。 */
    public int partCount() {
        return parts == null ? 0 : parts.length;
    }
}
