package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.Stance;

/**
 * 改上下文时的回归网（工单 Item 190，G451）。
 *
 * <p>基准文本 {@code advisor-context-golden.txt} 是<b>改动之前</b>跑出来的全文，逐字节钉住：
 * 有王国、{@code phase == RUNNING} 的正常对局里，{@code AdvisorContext.build}（托管给模型的上下文）
 * 与 {@code AdvisorContext.worldOverview}（{@code query_world(scope=world)} 的内容）一个字符都不许变。
 * 本次改动只该影响「没有自己的王国」那条分支。</p>
 *
 * <p>基准随后只随产品明确改动刷新过一次：城市不再新建城墙，{@code AdvisorContext} 不再输出
 * 已废弃的「墙 N」，故各城明细行同步去掉该字段；其余行文、顺序和总览保持逐字节钉住。</p>
 *
 * <p>{@code query_world(scope=self)} 走的是 {@code SnapshotBackend.worldSummary()} →
 * {@code AdvisorClient.detailText}，那段依赖 Minecraft 语言文件，单测源集加载不了；
 * 但它本次<b>一行没动</b>（改动只在守卫条件上），所以这里用上下文 + 世界总览两条路径当回归网，
 * 报告里另有 diff 证据。</p>
 */
class AdvisorContextGoldenTest {

    private static final String GOLDEN = "/advisor-context-golden.txt";

    @Test
    void normalGameTextIsByteForByteUnchanged() throws IOException {
        String golden = read(GOLDEN);
        String context = section(golden, "=== context ===", "=== overview ===");
        String overview = section(golden, "=== overview ===", null);
        SimSnapshot snap = goldenSnapshot();

        assertEquals(context, AdvisorContext.build(snap, 1), "托管上下文变了");
        assertEquals(overview, AdvisorContext.worldOverview(snap, 1), "世界总览变了");
    }

    // ---------------------------------------------------------------- 基准世界

    private static SimSnapshot goldenSnapshot() {
        List<PolityInfo> polities = new ArrayList<>();
        polities.add(new PolityInfo(1, "我方", 0xFF00FF00, 6, 14, 12, "human", "uuid-self", List.of(3), 0));
        polities.add(new PolityInfo(2, "黄沙联盟", 0xFFFFAA00, 21, 4, 12));
        polities.add(new PolityInfo(3, "北国", 0xFF00AAFF, 31, 4, 8));

        List<CityInfo> cities = new ArrayList<>();
        for (int i = 1; i <= 14; i++) {
            cities.add(city(i, 1, "我方城" + i, 100 + i));
        }
        for (int i = 21; i <= 24; i++) {
            cities.add(city(i, 2, "黄沙城" + i, 150 + i));
        }
        for (int i = 31; i <= 34; i++) {
            cities.add(city(i, 3, "北国城" + i, 170 + i));
        }

        List<ArmyInfo> armies = new ArrayList<>();
        armies.add(new ArmyInfo(7, 1, 33, 0, 0, 33, 0, false));
        armies.add(new ArmyInfo(8, 1, 21, 0, 0, 22, 22, true));

        List<EventInfo> events = new ArrayList<>();
        long seq = 1;
        for (int d = 30; d <= 45; d++) {
            events.add(new EventInfo(seq++, d, 0, 1, 2, 0, 0, "worldbox.event.battle",
                    List.of("城" + d, "兵" + d)));
        }

        List<StanceInfo> stances = new ArrayList<>();
        stances.add(new StanceInfo(1, 2, Stance.WAR.ordinal(), 0));
        stances.add(new StanceInfo(1, 3, Stance.ALLIANCE.ordinal(), 5));

        return new SimSnapshot(42L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, events, SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }

    private static CityInfo city(int id, int polityId, String name, int population) {
        return new CityInfo(id, polityId, name, id * 4, id * 3, population, 50, 10, 60, 1, 0, 30, 4,
                id % 2 == 0 ? "muster" : "defend");
    }

    // ---------------------------------------------------------------- 读基准

    private static String read(String resource) throws IOException {
        try (InputStream in = AdvisorContextGoldenTest.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("基准文本不在 classpath 上：" + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 取出 {@code from} 之后、{@code to} 之前的正文（去掉两头的分隔行与末尾换行）。 */
    private static String section(String text, String from, String to) {
        int start = text.indexOf(from);
        if (start < 0) {
            throw new IllegalArgumentException("基准文本里没有：" + from);
        }
        start += from.length();
        if (start < text.length() && text.charAt(start) == '\n') {
            start++;
        }
        int end = to == null ? text.length() : text.indexOf(to, start);
        if (end < 0) {
            throw new IllegalArgumentException("基准文本里没有：" + to);
        }
        String body = text.substring(start, end);
        while (body.endsWith("\n")) {
            body = body.substring(0, body.length() - 1);
        }
        return body;
    }
}
