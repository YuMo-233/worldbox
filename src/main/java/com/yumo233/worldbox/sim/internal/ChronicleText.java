package com.yumo233.worldbox.sim.internal;

import java.nio.charset.StandardCharsets;

/** 年表摘要沿用存档王国名的 UTF-8 字节上限。 */
final class ChronicleText {
    static final int MAX_BYTES = 128;
    private static final String SEPARATOR = " · ";
    private static final int SEPARATOR_BYTES = SEPARATOR.getBytes(StandardCharsets.UTF_8).length;

    private ChronicleText() {}

    static String names(String... names) {
        int bytesPerName = (MAX_BYTES - (names.length - 1) * SEPARATOR_BYTES) / names.length;
        String[] parts = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            parts[i] = fit(names[i], bytesPerName);
        }
        return String.join(SEPARATOR, parts);
    }

    static String fit(String text, int maxBytes) {
        if (text == null) {
            return "";
        }
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        int end = text.length();
        while (bytes > maxBytes) {
            int start = text.offsetByCodePoints(end, -1);
            bytes -= text.substring(start, end).getBytes(StandardCharsets.UTF_8).length;
            end = start;
        }
        return text.substring(0, end);
    }
}
