package com.yumo233.worldbox.client.photo;

/**
 * 一个标点的落点与归属（工单 item 121 §1.3）。
 *
 * <p>{@link #sentence()} 就是下一轮发言自动带上的那句人话：
 * 「我说的是 (12, 64, 34) 这里，属于「长安」（赤）」。海面、地图外、无主之地各有各的说法，
 * 不硬编一座城。</p>
 */
public record PinTarget(int x, int y, int z, int surfaceY,
                        boolean outside, boolean sea,
                        int polityId, String polityName,
                        int cityId, String cityName) {

    public PinTarget {
        polityName = polityName == null ? "" : polityName;
        cityName = cityName == null ? "" : cityName;
    }

    /** 这句话会进聊天输入框 / 模型上下文。 */
    public String sentence() {
        return "我说的是 (" + x + ", " + y + ", " + z + ") 这里，" + clause();
    }

    /** 归属那一小句（不含坐标）。 */
    public String clause() {
        if (outside) {
            return "这里在地图外";
        }
        if (sea) {
            return "这里是海面";
        }
        if (polityId == 0) {
            return "这里是无主之地";
        }
        if (!cityName.isBlank()) {
            return "属于「" + cityName + "」（" + polityName + "）";
        }
        return "属于「" + polityName + "」的领地";
    }

    /** 给参谋上下文用的一行（消费后即清掉）。 */
    public String contextLine() {
        return "玩家刚才在世界里标了个点：" + sentence() + "。";
    }
}
