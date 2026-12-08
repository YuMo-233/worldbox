package com.yumo233.worldbox.client.photo;

/**
 * 一个标点的落点与归属（工单 item 121 §1.3）。
 *
 * <p>标点是「我说的就是这儿」：<b>不发图、不调模型、不往请求体里塞隐藏上下文</b>。
 * 落点后只把一句人话 {@link #prefill()} 预填进聊天输入框，玩家看得见、能改、自己按发送。
 * 海面、地图外、无主之地各有各的说法，不硬编一座城。</p>
 */
public record PinTarget(int x, int y, int z, int surfaceY,
                        boolean outside, boolean sea,
                        int polityId, String polityName,
                        int cityId, String cityName) {

    public PinTarget {
        polityName = polityName == null ? "" : polityName;
        cityName = cityName == null ? "" : cityName;
    }

    /** 预填进聊天输入框的那句话：「（坐标 12, 34，在「长安」附近）我想说的是这里：」。 */
    public String prefill() {
        return label() + "我想说的是这里：";
    }

    /** 坐标 + 归属那一小段，给预填和屏幕提示共用。 */
    public String label() {
        return "（坐标 " + x + ", " + z + "，" + where() + "）";
    }

    /** 归属那半句。 */
    public String where() {
        if (outside) {
            return "地图外";
        }
        if (sea) {
            return "海面";
        }
        if (polityId == 0) {
            return "无主地";
        }
        if (!cityName.isBlank()) {
            return "在「" + cityName + "」附近";
        }
        return "在「" + polityName + "」的领地";
    }
}
