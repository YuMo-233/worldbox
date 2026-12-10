package com.yumo233.worldbox.client.context;

import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.yumoai.PhotoAim;

/**
 * 世界信息那几行字的纯逻辑：怎么写、快门坐标怎么挑。
 *
 * <p>为什么单独一个类：这里一条 {@code net.minecraft} 都不引用（相机、鼠标、准星由
 * {@link WorldInfoSource} 在客户端线程采好再传进来），所以 JUnit 直接钉得死——和
 * {@link ScreenProjector} 同一个路数。拍照那一刻的取景坐标分三个分支（近景段认准星方块、
 * 沙盘与正交段认屏幕射线打到的平面格、都打不到就是没打到地面），全在这里判。</p>
 *
 * <p>分工见 {@link WorldInfoSource}：天数与速度归参谋那份局势文本，这里只写镜头与选中。</p>
 */
public final class WorldInfoText {

    /** 普通对话轮的小节标题。 */
    public static final String CHAT_HEADER = "当前镜头与选中（worldbox.world）";

    /** 拍照轮的小节标题（yumoai 自己还会在前面写「本轮是拍照轮…」）。 */
    public static final String PHOTO_HEADER = "本次取景（worldbox.world）";

    private WorldInfoText() {
    }

    /**
     * 这一轮的文本。{@code photo == false} 时不出现任何「拍照轮」字样，也不写天数和速度
     * （那两个在参谋局势文本里）。
     *
     * @param photo    是不是拍照轮
     * @param view     视角段
     * @param aim      拍照轮的取景坐标（普通轮用不到，传 {@link PhotoAim#none()}）
     * @param cursor   普通轮的光标世界点（拍照轮用不到）
     * @param hit      光标命中的城/军队
     * @param selected 当前选中的城/军队
     * @param polity   我的政体
     */
    public static String text(boolean photo, CameraView view, PhotoAim aim, PhotoAim cursor, String hit,
            String selected, String polity) {
        CameraView v = view == null ? CameraView.SANDBOX : view;
        StringBuilder sb = new StringBuilder(200);
        sb.append(photo ? PHOTO_HEADER : CHAT_HEADER).append('\n');
        sb.append(photo ? "- 取景坐标：" : "- 光标世界点：").append(aimText(photo ? aim : cursor)).append('\n');
        sb.append("- 视角：").append(v.label()).append('\n');
        sb.append("- 光标命中：").append(blankToNone(hit)).append('\n');
        sb.append("- 当前选中：").append(blankToNone(selected)).append('\n');
        sb.append("- 我的政体：").append(blankToNone(polity));
        return sb.toString();
    }

    /** 取景坐标那一行的人话。 */
    public static String aimText(PhotoAim aim) {
        if (aim == null || !aim.hasPoint()) {
            return "没打到地面（镜头对着天空或地图外）";
        }
        return aim.text();
    }

    /**
     * 从「准星方块 / 屏幕射线平面格 / 都没有」三选一挑坐标。
     *
     * <p>近景段先认准星方块；沙盘与正交段走屏幕射线打到远地形。都打不到就是
     * {@link PhotoAim#none()}——按 item 191 的约定，不再拿光标底下的城/军队兜底。</p>
     *
     * @param shotView   拍照时的视角段
     * @param block      近景段准星方块 {@code {x,y,z}}，没有传 {@code null}
     * @param flat       射线打到的平面格 {@code {x,z}}，没有传 {@code null}
     * @param surfaceY   平面格的地表高度
     */
    public static PhotoAim aim(CameraView shotView, int[] block, int[] flat, int surfaceY) {
        if (shotView == CameraView.NEAR && block != null && block.length >= 3) {
            return PhotoAim.block(block[0], block[1], block[2]);
        }
        if (flat != null && flat.length >= 2) {
            return PhotoAim.flat(flat[0], Math.max(0, surfaceY), flat[1]);
        }
        return PhotoAim.none();
    }

    // ================================================================ 选中 / 政体

    /**
     * 当前选中的城或军队。{@code kind} 用 {@link SimSnapshot#SELECT_NONE}/
     * {@link SimSnapshot#SELECT_CITY}/{@link SimSnapshot#SELECT_ARMY}。
     */
    public static String describeSelection(SimSnapshot snapshot, int kind, int id) {
        if (snapshot == null) {
            return "无";
        }
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city != null) {
                return "城「" + city.name() + "」" + politySuffix(snapshot, city.polityId());
            }
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army != null) {
                return "军队#" + id + politySuffix(snapshot, army.polityId());
            }
        }
        return "无";
    }

    /** 光标底下的候选实体（普通轮与拍照轮都用来写「光标命中」）。 */
    public static String describeCandidate(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
        if (snapshot == null || candidate == null) {
            return "无";
        }
        if (candidate.kind() == SimSnapshot.SELECT_CITY) {
            return describeSelection(snapshot, SimSnapshot.SELECT_CITY, candidate.id());
        }
        if (candidate.kind() == SimSnapshot.SELECT_ARMY) {
            return describeSelection(snapshot, SimSnapshot.SELECT_ARMY, candidate.id());
        }
        return "无";
    }

    /** 玩家自己的政体：{@code #id「名」}，还没建国（{@code selfPolityId <= 0}）就是「无」。 */
    public static String describeSelf(SimSnapshot snapshot, int selfPolityId) {
        if (snapshot == null || selfPolityId <= 0) {
            return "无";
        }
        SimSnapshot.PolityInfo polity = snapshot.polity(selfPolityId);
        return "#" + selfPolityId + "「" + (polity == null ? "?" : polity.name()) + "」";
    }

    private static String politySuffix(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? "" : "（" + polity.name() + "）";
    }

    private static String blankToNone(String text) {
        return text == null || text.isBlank() ? "无" : text.trim();
    }
}
