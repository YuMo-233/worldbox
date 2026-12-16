package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 「开局实验预设」（Item 322）：点一个按钮 = 把一整组开局参数一起下发。
 *
 * <p>为什么不塞进 {@link SetupPresets}：那边是「一条字段、一组档位」，页面契约按 {@code preset-}
 * 前缀数按钮（{@code SetupSimpleModeTest} 会拿 {@code SetupPresets.ids()} 与页面里的
 * {@code preset-*} 对等起来）；这里是「多条字段同时套用」，id 走 {@code scene-} 前缀，两者互不干扰。</p>
 *
 * <p>每组三部分，照工单口径：<b>地形</b>（棋盘大小 {@code worldSize} + 种子 {@code worldSeed}——
 * 规则层没有「地形类型」这个字段，沙盘地形就是这两项算出来的噪声）、<b>部落数</b>
 * （{@code wildAiPolities}）、<b>规则</b>（人口 / 边境 / 行军 / 时长 / 速度 / 上帝工具 / AI 宣战）。</p>
 *
 * <p>值一律原样下发，区间校验仍在服务端 {@code GameRules.set}——这里不复制一份范围，
 * 免得两处口径走偏；单测拿 {@code GameRules} 自己过一遍，确认每组都落得下去。
 * 想自己调的人走下面六张卡与高级设置，那就是「自定义」入口。</p>
 */
public final class SetupStartPresets {

    /** 一条要下发的规则：字段键 + 原始值，和高级档输入框走同一个 {@code GameRules.set}。 */
    public record Rule(String fieldKey, String value) {}

    /**
     * 一组开局参数：页面元素 id、名字在语言文件里的尾段、按顺序下发的规则。
     *
     * <p>{@code suffix} 只用来拼 {@code worldbox.hud.setup.start_preset.<suffix>}，
     * Java 里一个中文字都不写（文案全在语言文件，中英各一份）。</p>
     */
    public record Scene(String id, String suffix, List<Rule> rules) {}

    /** id 前缀；页面与命中框都按它认「这是一组开局参数」，不是单条规则的预设。 */
    public static final String ID_PREFIX = "scene-";

    private static Rule rule(String fieldKey, String value) {
        return new Rule(fieldKey, value);
    }

    /**
     * 四组开局参数。种子写成固定值：所谓「地形预设」就是「同一种子算出来的同一张地貌」，
     * 想随机就把高级档的种子改回 0（那是「自定义」入口，不在预设里）。
     */
    public static final List<Scene> SCENES = List.of(
            // 空盘演练：只有玩家一个部落，慢慢造城看布局
            new Scene("scene-empty", "empty", List.of(
                    rule("worldSize", "1024"),
                    rule("worldSeed", "20260101"),
                    rule("wildAiPolities", "0"),
                    rule("startPopulation", "20"),
                    rule("maxGameDays", "0"),
                    rule("globalSpeed", "4"),
                    rule("aiCanDeclareWarOnPlayer", "true"))),
            // 双雄对峙：小棋盘 + 两个野生部落，接敌快、一局短
            new Scene("scene-duel", "duel", List.of(
                    rule("worldSize", "512"),
                    rule("worldSeed", "20260102"),
                    rule("wildAiPolities", "2"),
                    rule("startPopulation", "20"),
                    rule("settleMinDistance", "64"),
                    rule("warPrepDays", "3"),
                    rule("maxGameDays", "7200"),
                    rule("globalSpeed", "4"),
                    rule("aiCanDeclareWarOnPlayer", "true"))),
            // 三足鼎立：默认规格的三国局（标准世界 + 三个部落 + 标准备战）
            new Scene("scene-triple", "triple", List.of(
                    rule("worldSize", "1024"),
                    rule("worldSeed", "20260103"),
                    rule("wildAiPolities", "3"),
                    rule("startPopulation", "20"),
                    rule("settleMinDistance", "100"),
                    rule("warPrepDays", "5"),
                    rule("maxGameDays", "7200"),
                    rule("globalSpeed", "4"),
                    rule("aiCanDeclareWarOnPlayer", "true"))),
            // 八王混战：满编部落 + 快节奏 + 上帝工具对所有 OP 开放，压性能与外交
            new Scene("scene-chaos", "chaos", List.of(
                    rule("worldSize", "1024"),
                    rule("worldSeed", "20260104"),
                    rule("wildAiPolities", "8"),
                    rule("startPopulation", "40"),
                    rule("settleMinDistance", "64"),
                    rule("marchSpeedBlocksPerDay", "8"),
                    rule("warPrepDays", "3"),
                    rule("maxGameDays", "3600"),
                    rule("globalSpeed", "8"),
                    rule("godToolsEnabled", "false"),
                    rule("aiCanDeclareWarOnPlayer", "true"))));

    private SetupStartPresets() {}

    /** 按元素 id 找一组；不是开局预设就返回 null。 */
    public static Scene byId(String id) {
        if (id == null) {
            return null;
        }
        for (Scene scene : SCENES) {
            if (scene.id().equals(id)) {
                return scene;
            }
        }
        return null;
    }

    /** 全部 id，页面契约与命中框清单共用。 */
    public static List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (Scene scene : SCENES) {
            ids.add(scene.id());
        }
        return ids;
    }

    /** 这组参数的名字在语言文件里的键。 */
    public static String labelKey(Scene scene) {
        return "worldbox.hud.setup.start_preset." + scene.suffix();
    }

    /**
     * 当前规则是否正好等于这一组：逐条比，差一条就不算选中。
     *
     * @param valueOf 按字段键读当前值（界面上读服务端下发的状态，单测里读假数据）
     */
    public static boolean matches(Scene scene, Function<String, String> valueOf) {
        if (scene == null || valueOf == null) {
            return false;
        }
        for (Rule rule : scene.rules()) {
            String now = valueOf.apply(rule.fieldKey());
            if (now == null || !rule.value().equalsIgnoreCase(now.trim())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 这组里有没有「开局后锁死」的地图项（世界大小 / 种子）。
     *
     * <p>有的话开完局就不能整体套用了——界面据此置灰，不能靠服务端逐条拒来告诉人。</p>
     */
    public static boolean hasMapLocked(Scene scene, List<String> mapLockedFields) {
        if (scene == null || mapLockedFields == null) {
            return false;
        }
        for (Rule rule : scene.rules()) {
            if (mapLockedFields.contains(rule.fieldKey())) {
                return true;
            }
        }
        return false;
    }
}
