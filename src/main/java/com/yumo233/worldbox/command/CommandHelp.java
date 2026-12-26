package com.yumo233.worldbox.command;

import java.util.List;

/**
 * {@code /worldbox help} 的正文。<b>纯数据</b>：不碰任何 {@code net.minecraft} 类型，
 * 单测源集里直接断言「里面没有调试旋钮」。
 *
 * <p>内容口径：<b>玩家在游戏里会用的玩法命令</b>（进沙盘 / 上帝视角 / 时间 / 居民 / 城策 / 面板 / 开局），
 * 一行一条，写清干什么、参数是什么。画法调试旋钮（{@code /worldbox debug} 那一支）不写进来 ——
 * 它们只在拍对照图和排查时用到，混进帮助会让玩家以为是要日常敲的东西。
 * 真要查调试旋钮就敲 {@code /worldbox debug} 让客户端补全，或者翻 README 的命令表。</p>
 */
public final class CommandHelp {

    private CommandHelp() {}

    /** 帮助正文，一行一条（顺序就是展示顺序）。 */
    public static final List<String> LINES = List.of(
            "沙盘：",
            "/worldbox enter — 进沙盘（已经在沙盘里会再补发一次远景高度图）",
            "/worldbox leave — 回到进沙盘之前的世界",
            "/worldbox help — 看这份玩法命令表",
            "",
            "上帝工具（本局房主专属，开了规则卡之后只有房主能动）：",
            "/worldbox god on|off — 上帝视角：开 = 旁观者模式（自由飞），关 = 创造模式并落回地面",
            "/worldbox god status — 上帝工具开没开、谁是当前房主、你现在算不算能用",
            "/worldbox sculpt raise|lower|flatten <半径> <幅度> — 以视线落点为中心捏地形",
            "/worldbox sculpt undo — 撤销最近一次捏地形",
            "/worldbox settle <名字> — 在落点放一座移民城",
            "/worldbox settle for <政体ID> <名字> — 放进指定政体",
            "/worldbox order expand|attack <城号> — 让城扩张分城 / 出兵打城",
            "/worldbox disaster fire|plague|quake|drought|flood|swarm [半径] [强度] — 放天灾",
            "",
            "时间：",
            "/worldbox speed <0|1|2|4|8> — 模拟速度档",
            "/worldbox time jump <1d|7d|30d|1y|10y> — 快进到某天 / 某年",
            "/worldbox sim <子命令> — 模拟核心读数与步进",
            "",
            "沙盘里的东西：",
            "/worldbox residents list|count|info <居民ID>|spawn <数量> — 居民",
            "/worldbox city policy <城号> <muster|expand|defend> — 改城策",
            "/worldbox build status|flush [轮数] — 把模拟数字落成方块",
            "/worldbox trees <子命令> — 植被统计",
            "/worldbox log on|off — 事件日志",
            "/worldbox travel [city <城号>] — 游走",
            "",
            "界面（只对沙盘里的自己生效）：",
            "/worldbox ui hud|labels|territory|armies|panel [on|off|mode] — 开关各项",
            "/worldbox ui select <城号> | none | status — 选中城 / 看选中状态",
            "/worldbox far lod|info|status — 远景网格的实时读数",
            "/worldbox territory height [raw|rendered] — 疆域高度口径",
            "",
            "对局与存档：",
            "/worldbox game <start|three|go|reset|place|withdraw|next|status|rule ...> — 开局 / 落点 / 撤回 / 规则卡",
            "/worldbox diplo <子命令> — 外交",
            "/worldbox setup start|three|go|reset|status — 房间设置与开局",
            "/worldbox save info|now — 存档");

    /** 一整段文本（测试直接拿它做断言）。 */
    public static String text() {
        return String.join("\n", LINES);
    }
}
