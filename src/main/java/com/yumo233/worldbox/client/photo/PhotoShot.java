package com.yumo233.worldbox.client.photo;

/**
 * 一次拍照随照片带上的世界信息（工单 item 121 §1.2 / §1.4）。
 *
 * <p>纯数据 + 拼字符串，不引用 {@code net.minecraft}：单测直接构造 record 断言字段与文案，
 * 客户端只负责把光标点、选中实体、天数、速度、视角、政体凑齐。</p>
 *
 * <p>坐标有两种：沙盘/正交视角给平面格坐标 {@code (x, z)}（{@code blockCoordinates=false}），
 * 近景 3D 准星命中方块给方块坐标 {@code (x, y, z)}（{@code blockCoordinates=true}）。
 * 射线没打到地面时 {@code hasPoint=false}，文案写「坐标未知」，不要编一个 0。</p>
 *
 * @param day              当前天数（快照里的 day）
 * @param speed            速度倍率（1/2/4/8，0 = 暂停）
 * @param view             视角
 * @param x                世界 x（{@code hasPoint=false} 时无意义）
 * @param y                世界 y（沙盘取地表高度，3D 取方块 y）
 * @param z                世界 z
 * @param hasPoint         光标点是否有效
 * @param blockCoordinates true = 方块坐标三件套；false = 沙盘平面格坐标
 * @param selected         当前选中实体的人话描述（「城『长安』」/「无」）
 * @param polity           自己政体的人话描述（「#1『赤』」/「无」）
 * @param hit              光标命中物的人话描述（「城『长安』」/「无」）；沙盘上叠在点上的城/军
 */
public record PhotoShot(long day, int speed, PhotoView view,
                        int x, int y, int z, boolean hasPoint, boolean blockCoordinates,
                        String selected, String polity, String hit) {

    public PhotoShot {
        if (view == null) {
            view = PhotoView.SANDBOX;
        }
        day = Math.max(0L, day);
        selected = blankToNone(selected);
        polity = blankToNone(polity);
        hit = blankToNone(hit);
    }

    /** 「第 138 天」。 */
    public String dayText() {
        return "第 " + day + " 天";
    }

    /** 「3 倍速」/「已暂停」。 */
    public String speedText() {
        return speed <= 0 ? "已暂停" : speed + " 倍速";
    }

    /** 「坐标 12, 34」/「坐标 12, 64, 34」/「坐标未知」。 */
    public String coordinateText() {
        if (!hasPoint) {
            return "坐标未知";
        }
        return blockCoordinates ? "坐标 " + x + ", " + y + ", " + z : "坐标 " + x + ", " + z;
    }

    /**
     * 一行回执：「[照片] 已发送（第 138 天 · 3 倍速 · 沙盘视角 · 坐标 12, 34）」。
     *
     * <p>这是<b>后台注入信息</b>，只进 {@code extraContext}，不进聊天气泡（气泡里放玩家自己写的话
     * 和照片本身）。</p>
     */
    public String receipt() {
        return "[照片] 已发送（" + dayText() + " · " + speedText() + " · " + view.label()
                + " · " + coordinateText() + "）";
    }

    /**
     * 实际塞给 {@code YumoAi.sendPhoto(..., extraContext, ...)} 的第三个参数：
     * 回执在最前（一句话摘要），后面跟结构化明细。
     */
    public String modelContext() {
        return receipt() + "\n" + extraContext();
    }

    /**
     * 塞给 {@code YumoAi.sendPhoto(..., extraContext, ...)} 的结构化补充信息。
     *
     * <p>一行一条，模型好引用；最后一句明确允许引用坐标（工单 §1.4）。</p>
     */
    public String extraContext() {
        StringBuilder out = new StringBuilder(320);
        out.append("照片附带的世界信息：\n");
        out.append("- 天数：").append(dayText()).append('\n');
        out.append("- 速度：").append(speedText()).append('\n');
        out.append("- 视角：").append(view.label()).append('\n');
        out.append("- 光标世界点：");
        if (!hasPoint) {
            out.append("没打到地面（镜头对着天空或地图外）\n");
        } else if (blockCoordinates) {
            out.append("方块坐标 (").append(x).append(", ").append(y).append(", ").append(z).append(")\n");
        } else {
            out.append("沙盘平面格 (").append(x).append(", ").append(z)
                    .append(")，地表 y=").append(y).append('\n');
        }
        out.append("- 光标命中：").append(hit).append('\n');
        out.append("- 当前选中：").append(selected).append('\n');
        out.append("- 我的政体：").append(polity).append('\n');
        out.append("照片就是玩家正看着的画面，回答可以引用上面的坐标、天数和速度。");
        return out.toString();
    }

    private static String blankToNone(String text) {
        return text == null || text.isBlank() ? "无" : text.trim();
    }
}
