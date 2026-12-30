package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;

import java.util.Arrays;

/** 缓存当前地图版本。选版本和清缓存由调用方持地形锁，压缩在各版本自己的锁下进行。 */
final class HeightmapCompression {
    private SandboxHeightmap source;
    private Version current;

    Version select(SandboxHeightmap map) {
        if (source != map) {
            current = new Version(map.snapshot());
            source = map;
        }
        return current;
    }

    boolean isCurrent(Version version) {
        return current == version;
    }

    void clear() {
        source = null;
        current = null;
    }

    static Encoded encodeMap(SandboxHeightmap map) {
        return new Encoded(map.size(), map.seaLevel(), map.rawByteSize(), map.encode());
    }

    static final class Version {
        private SandboxHeightmap snapshot;
        private Encoded encoded;

        private Version(SandboxHeightmap snapshot) {
            this.snapshot = snapshot;
        }

        synchronized Encoded encode() {
            if (encoded == null) {
                encoded = encodeMap(snapshot);
                snapshot = null;
            }
            return encoded;
        }
    }

    record Encoded(int size, int seaLevel, int rawBytes, byte[] bytes) {
        int partCount(int partBytes) {
            return Math.max(1, (bytes.length + partBytes - 1) / partBytes);
        }

        byte[] part(int index, int partBytes) {
            int start = index * partBytes;
            return Arrays.copyOfRange(bytes, start, Math.min(bytes.length, start + partBytes));
        }
    }
}
