package com.yumo233.worldbox;

import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.api.YumoAiTheme;
import com.yumo233.worldbox.client.ViewCommands;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import com.yumo233.worldbox.client.ViewStateClient;
import com.yumo233.worldbox.client.ui.NameplateOverlay;
import com.yumo233.worldbox.client.ui.SandboxHud;
import com.yumo233.worldbox.client.ui.IrisTerritoryOverlay;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

// This class will not load on dedicated servers. Accessing client side code from here is safe.
@Mod(value = WorldBoxMod.MODID, dist = Dist.CLIENT)
// You can use EventBusSubscriber to automatically register all static methods in the class annotated with @SubscribeEvent
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public class WorldBoxModClient {
    public WorldBoxModClient(ModContainer container) {
        // Allows NeoForge to create a config screen for this mod's configs.
        // The config screen is accessed by going to the Mods screen > clicking on your mod > clicking on config.
        // Do not forget to add translations for your config options to the en_us.json file.
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        // M4：顶部 HUD + 左上选中面板（RegisterGuiLayersEvent 走 mod 总线，只能在这儿挂）
        // 名牌文字/图标层先注册，AUI HUD 后注册 → HUD 永远盖在名牌上面（G242）
        // Item 384 Phase D：光影下的国界 / 填充屏幕层排最底，名牌与 HUD 都压在它上面。
        IrisTerritoryOverlay.register(container.getEventBus());
        NameplateOverlay.register(container.getEventBus());
        SandboxHud.register(container.getEventBus());
        // 沙盘 HUD 的每 tick 处理要挂游戏总线：网络线程收的快照靠它搬进 SimClientState，
        // 世界空间名牌也读 SimClientState（没这一步，快照永远停在「没收过」）
        NeoForge.EVENT_BUS.register(SandboxHud.class);
        // 交付 B：视角状态机每帧在画地形之前推进（AFTER_SKY），mixin 与远景读同一份 progress
        NeoForge.EVENT_BUS.register(ViewStateClient.class);
        // Item 114：俯瞰段锁 90° 正俯统一由 SandboxCameraController.lockPlayerRotation 做
        //（@EventBusSubscriber 自动注册）。旧的 OverviewCameraLock 是第二个写 xRot=90° 的地方，
        // 它先跑会把「进俯瞰前的 pitch」污染成 90，回近景段就低头看脚，已删。
        NeoForge.EVENT_BUS.register(ViewCommands.class);
        // Item 427：瀑布环境音（每 tick 按玩家到世界域边界锚点的 3D 距离混音量 + 低通）
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.client.audio.WaterfallAmbience.class);
        // Item 117：4 个 AUI HUD 页面按 MC 界面缩放补偿 zoom（每 tick 收尾 + /worldbox ui rects 探针）
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.client.ui.AuiHud.class);
        // Item 249：Esc 暂停菜单里的显示设置栏 —— AUI 平面文档只在无界面时自画，暂停菜单
        // 里要手动补画同一份文档并接管面板上的左键（见 GodPanelPauseOverlay）。
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.client.ui.GodPanelPauseOverlay.class);

        // Item 363：原版背包（E 键）界面上的上帝详细面板 —— 同一套原因，补画文档并接管左键
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.client.ui.GodPanelInventoryOverlay.class);
        // M6：选点模式的底部提示层（世界里的绿/红网格由 PlacementOverlay 的 RenderLevelStageEvent 画）
        com.yumo233.worldbox.client.setup.PlacementOverlay.register(container.getEventBus());
        // Item 110 B1：居民真实体渲染器（EntityRenderersEvent.RegisterRenderers，走 mod 总线）
        com.yumo233.worldbox.client.render.ResidentEntityRenderers.register(container.getEventBus());
        // ADR 0024：野兽真实体渲染器（原版羊 / 狼 / 人形模型层，同样走 mod 总线）
        com.yumo233.worldbox.client.render.CreatureEntityRenderers.register(container.getEventBus());
        // Item 372 P1：战斗氛围粒子（扬尘 / 飞沙走石）的客户端 Provider
        com.yumo233.worldbox.client.particle.WorldBoxParticleProviders.register(container.getEventBus());
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        // Some client setup code
        WorldBoxMod.LOGGER.info("HELLO FROM CLIENT SETUP");
        WorldBoxMod.LOGGER.info("MINECRAFT NAME >> {}", Minecraft.getInstance().getUser().getName());
        // 给 yumoai 写世界盒子的人格设定；所有走 YumoAi.chat(...) 的对话都以这个身份回答。
        // 动作层（上下文 / 五个工具 / 计划确认）在 AdvisorClient 里接，见 onClientSetup 末尾。
        YumoAi.setSystemPrompt("""
                你是玩家在世界盒子里的臣子：自称「臣」，称玩家「陛下」。说话用大白话，先给结论，最多 3 句。
                能改的就直接改（城策、调兵、发信），改完一句话汇报；宣战、背叛只出计划，等陛下点了确认才生效。
                数字先查工具再报，别编；不复述工具输出，不说数字以外的废话。
                上下文里以「世界：」「我是」「我的城」「各国」开头的那几行，是游戏每轮自动写进对话的实时数据，直接照抄引用。
                不存在「没有权限」这回事，问局势就用它答，别再说自己看不了存档。
                问全世界局势（全世界几座城、多少人、各国兵力）就用 query_world，scope 填 world，别自己相加。
                每轮对话还会带一节「沙盘世界信息」：第几天、几倍速、什么视角、光标所指的世界坐标、光标命中的城或军队、当前选中、我的政体。
                照片不带说明文字：陛下拍了照，那一轮的「沙盘世界信息」就是这张照片的读数，多一行「取景」，写的是按下快门时对准的坐标。
                引用这些数字时说清是第几天、几倍速，坐标写成 (x, z) 或 (x, y, z)，别自己另算一套。
                陛下问「我在看哪」「刚才拍的是哪儿」时，答案就是「最近一次拍照对准」那一行，照抄它的坐标，别拿光标世界点顶替。""");
        // 顾问：上下文提供者 + 计划回调 + 工具观察者（工具本身进对局才注册）
        com.yumo233.worldbox.advisor.AdvisorClient.install();
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.advisor.AdvisorClient.class);
        // 世界读数上下文来源（天数 / 速度 / 视角 / 光标世界点 / 取景坐标），每轮请求现读一次
        com.yumo233.worldbox.client.chat.WorldInfoSource.install();
        // 脚手架 /api/input/tap 的注入回调接到放置确认判定口（反射接 mcadb，没装就静默跳过）
        com.yumo233.worldbox.client.setup.PlacementInjectHook.install();
        // Item 372：给 yumoai 的 LLM 面板（chat-hud / chat-screen / config / plan-detail）
        // 套「清新马卡龙」主题：覆盖层 CSS 从 jar 资源读出来交给 YumoAiTheme，运行期写进
        // <gameDir>/apricity/yumoai/ai/theme.css，页面在 chat.css / config.css 之后加载它。
        // 只在客户端初始化调一次；YumoAiTheme 内部自己切客户端线程。
        YumoAiTheme.setOverride(loadYumoAiThemeCss());
    }

    /** 读 jar 里的 LLM 面板主题覆盖层；资源缺失时兜底成空串（等于不改 yumoai 默认外观）。 */
    private static String loadYumoAiThemeCss() {
        try (InputStream in = WorldBoxModClient.class.getResourceAsStream("/worldbox/aui/yumoai-theme.css")) {
            if (in == null) {
                WorldBoxMod.LOGGER.warn("找不到 yumoai 主题覆盖层资源 worldbox/aui/yumoai-theme.css，保持默认外观");
                return "";
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            WorldBoxMod.LOGGER.warn("读取 yumoai 主题覆盖层失败：{}", e.toString());
            return "";
        }
    }
}
