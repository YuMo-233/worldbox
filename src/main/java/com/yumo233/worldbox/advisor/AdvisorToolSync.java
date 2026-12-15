package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.function.Supplier;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.api.ApiTool;

/**
 * 「什么时候把参谋工具挂到模型手上」（工单 Item 190）。
 *
 * <p>判据只有一条：<b>手上有没有世界快照</b>。以前是「对局正在跑（{@code phase == RUNNING}）」，
 * 于是沙盘（{@code phase == IDLE}）里模型一个工具都没有 —— 明明看得见几十座城，
 * 问它「现在几座城」也答不出来。沙盘本来就该能查、能出计划卡。</p>
 *
 * <p><b>写操作不在这里挡。</b>沙盘不是对局，三个写类工具（{@code set_city_policy} /
 * {@code order_army} / {@code send_mail}）照样会挂上，但真走到服务端时会被
 * {@code AiActionService} 的 phase 校验拒掉（「对局不在进行中…参谋不能动手」）。
 * 这是本次的预期行为：沙盘里参谋只能查询、只能出计划卡，不能真落外交 / 军事动作。
 * 要放开的话得先想清楚沙盘该不该有真实后果 —— 不要顺手把那个校验删了。</p>
 *
 * <p>拆成独立类是因为 {@link AdvisorClient} 依赖 Minecraft 客户端类，单测源集里加载不了；
 * 把「有快照就挂、没快照就摘」这段判断和注册循环放在这个纯类里，单测才能驱动
 * <b>真正的生产代码路径</b>，而不是只断言一个常量。</p>
 */
public final class AdvisorToolSync {

    /** 这次调用让挂载状态变成了什么。 */
    public enum Change {
        /** 没变（本来就在 / 本来就不在）。 */
        NONE,
        /** 刚挂上。 */
        MOUNTED,
        /** 刚摘下。 */
        UNMOUNTED
    }

    /** 真正落到注册表上的动作；生产走 {@link #yumoAiSink()}，单测可以塞自己的。 */
    public interface ToolSink {
        void register(ApiTool tool);

        void unregister(String name);
    }

    private boolean mounted;

    /** 有快照就该挂工具（沙盘也算 —— 见类注释）。 */
    public static boolean shouldMount(SimSnapshot snapshot) {
        return snapshot != null;
    }

    /** 生产用的落点：yumoai 的全局工具表。 */
    public static ToolSink yumoAiSink() {
        return new ToolSink() {
            @Override
            public void register(ApiTool tool) {
                YumoAi.registerTool(tool);
            }

            @Override
            public void unregister(String name) {
                YumoAi.unregisterTool(name);
            }
        };
    }

    public boolean mounted() {
        return mounted;
    }

    /**
     * 按「有没有快照」把工具表对齐一次；状态没变就什么都不做（每 tick 都会调）。
     *
     * @param hasSnapshot 手上有没有世界快照（由 {@link #shouldMount} 算，或直接给）
     * @param tools       要挂的工具表；只在真需要挂的时候才取，避免每 tick 白造 8 个工具
     */
    public Change sync(boolean hasSnapshot, Supplier<List<ApiTool>> tools, ToolSink sink) {
        if (hasSnapshot == mounted) {
            return Change.NONE;
        }
        if (hasSnapshot) {
            for (ApiTool tool : tools.get()) {
                sink.register(tool);
            }
            mounted = true;
            return Change.MOUNTED;
        }
        for (ApiTool tool : tools.get()) {
            sink.unregister(tool.name());
        }
        mounted = false;
        return Change.UNMOUNTED;
    }
}
