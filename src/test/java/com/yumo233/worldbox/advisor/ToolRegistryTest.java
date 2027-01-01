package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.advisor.AdvisorTools.Result;
import com.yumo233.yumoai.core.YumoAiTools;
import com.yumo233.yumoai.api.ApiTool;

/**
 * 工具表与 yumoai 全局注册表的关系（工单 §3，G322）。
 *
 * <p>要钉两件事：①不进对局时 worldbox 一个工具都不注册，yumoai 的工具快照是空表，
 * 请求体因此不带 {@code tools} 字段（yumoai 侧 {@code ToolAbilitiesTest} 钉过
 * 「空表 → JSON 里没有 tools」，这里钉 worldbox 侧的「空」）；②参谋工具注册后能按名字找回、
 * 注销后不留残渣。</p>
 *
 * <p>{@link YumoAiTools} 引用了 {@code net.minecraft.client.Minecraft}，但只在方法体里用，
 * 类加载不触发，所以单测源集（没有 Minecraft）能直接调它。</p>
 */
class ToolRegistryTest {

    @AfterEach
    void clearRegistry() {
        YumoAiTools.clear();
    }

    @Test
    void emptyRegistryMeansTheRequestCarriesNoTools() {
        YumoAiTools.clear();
        assertTrue(YumoAiTools.snapshot().isEmpty(), "没有工具时快照必须是空表，否则请求会带上空的 tools 字段");
    }

    @Test
    void allAdvisorToolsRoundTripThroughTheGlobalRegistry() {
        YumoAiTools.clear();
        List<ApiTool> tools = AdvisorTools.all(new QuietBackend());
        for (ApiTool tool : tools) {
            YumoAiTools.register(tool);
        }
        assertEquals(16, tools.size());
        assertTrue(tools.stream().anyMatch(t -> t.name().equals(AdvisorTools.LOCAL_WORK)));
        assertEquals(tools.size(), YumoAiTools.snapshot().size(), "全部参谋工具都要进快照");
        assertNull(YumoAiTools.find("settle"), "旧建城入口只保留内部计划步骤类型");
        assertNull(YumoAiTools.find("develop"), "仅限本地玩家原话的发展指令不能作为模型工具暴露");
        for (ApiTool tool : tools) {
            assertNotNull(YumoAiTools.find(tool.name()), "注册后要能按名字找回：" + tool.name());
        }

        List<String> names = new ArrayList<>();
        for (ApiTool tool : tools) {
            names.add(tool.name());
            YumoAiTools.unregister(tool.name());
        }
        for (String name : names) {
            assertNull(YumoAiTools.find(name), "注销后不该还找得到：" + name);
        }
        assertFalse(YumoAiTools.snapshot().size() > 0, "全注销后快照要回到空表");
    }

    /** 这个用例不关心工具调没调世界，只要一个能编译通过的假后端。 */
    private static final class QuietBackend implements AdvisorTools.Backend {
        @Override public String worldSummary() { return ""; }
        @Override public String worldOverview() { return ""; }
        @Override public String politySummary(int polityId) { return ""; }
        @Override public Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops,
                boolean confirmed) { return Result.ok(""); }
        @Override public Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) { return Result.ok(""); }
        @Override public Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) { return Result.ok(""); }
        @Override public String mailboxText() { return ""; }
        @Override public String allianceText() { return ""; }
        @Override public Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) { return Result.ok(""); }
    }
}
