package com.yumo233.worldbox;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.command.WorldBoxCommands;
import com.yumo233.worldbox.entity.FarmProduction;
import com.yumo233.worldbox.far.HeightmapTerrainSource;
import com.yumo233.worldbox.advisor.AdvisorEventSink;
import com.yumo233.worldbox.far.WorldBoxNetwork;
import com.yumo233.worldbox.game.GameRuleSet;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxChunkManager;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxEnvironment;
import com.yumo233.worldbox.sandbox.SandboxSimStore;
import com.yumo233.worldbox.sandbox.SetupSyncService;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.worldgen.WorldBoxWorldgen;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

// The value here should match an entry in the META-INF/neoforge.mods.toml file
@Mod(WorldBoxMod.MODID)
public class WorldBoxMod {
    // Define mod id in a common place for everything to reference
    public static final String MODID = "worldbox";
    // Directly reference a slf4j logger
    public static final Logger LOGGER = LogUtils.getLogger();
    // Create a Deferred Register to hold Blocks which will all be registered under the "worldbox" namespace
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    // Create a Deferred Register to hold Items which will all be registered under the "worldbox" namespace
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    // Create a Deferred Register to hold CreativeModeTabs which will all be registered under the "worldbox" namespace
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    // 居民实体类型（Item 110 B1）：三个种族各一条，具体建法在 entity/ResidentEntityTypes
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);

    // Creates a new Block with the id "worldbox:example_block", combining the namespace and path
    public static final DeferredBlock<Block> EXAMPLE_BLOCK = BLOCKS.registerSimpleBlock("example_block", BlockBehaviour.Properties.of().mapColor(MapColor.STONE));
    // Creates a new BlockItem with the id "worldbox:example_block", combining the namespace and path
    public static final DeferredItem<BlockItem> EXAMPLE_BLOCK_ITEM = ITEMS.registerSimpleBlockItem("example_block", EXAMPLE_BLOCK);

    // Creates a new food item with the id "worldbox:example_id", nutrition 1 and saturation 2
    public static final DeferredItem<Item> EXAMPLE_ITEM = ITEMS.registerSimpleItem("example_item", new Item.Properties().food(new FoodProperties.Builder()
            .alwaysEdible().nutrition(1).saturationModifier(2f).build()));

    // Creates a creative tab with the id "worldbox:example_tab" for the example item, that is placed after the combat tab
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> EXAMPLE_TAB = CREATIVE_MODE_TABS.register("example_tab", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.worldbox")) //The language key for the title of your CreativeModeTab
            .withTabsBefore(CreativeModeTabs.COMBAT)
            .icon(() -> EXAMPLE_ITEM.get().getDefaultInstance())
            .displayItems((parameters, output) -> {
                output.accept(EXAMPLE_ITEM.get());// Add the example item to the tab. For your own tabs, this method is preferred over the event
            }).build());

    // The constructor for the mod class is the first code that is run when your mod is loaded.
    // FML will recognize some parameter types like IEventBus or ModContainer and pass them in automatically.
    public WorldBoxMod(IEventBus modEventBus, ModContainer modContainer) {
        // Register the commonSetup method for modloading
        modEventBus.addListener(this::commonSetup);

        // Register the Deferred Register to the mod event bus so blocks get registered
        BLOCKS.register(modEventBus);
        // Register the Deferred Register to the mod event bus so items get registered
        ITEMS.register(modEventBus);
        // Register the Deferred Register to the mod event bus so tabs get registered
        CREATIVE_MODE_TABS.register(modEventBus);
        // Item 372 P1：战斗氛围粒子类型（扬尘 / 飞沙走石）
        com.yumo233.worldbox.particle.WorldBoxParticles.PARTICLE_TYPES.register(modEventBus);
        // Item 427：瀑布环境音的两个声音事件（只复用原版 ogg，不新增音频文件）
        com.yumo233.worldbox.audio.WorldBoxSounds.SOUND_EVENTS.register(modEventBus);
        // 居民实体类型（Item 110 B1）与它们的属性：属性必须在 EntityAttributeCreationEvent 里补齐，
        // 否则 LivingEntity 构造器拿不到 AttributeSupplier，召唤瞬间就 NPE。
        com.yumo233.worldbox.entity.RealmSoldier.bootstrap();
        modEventBus.addListener(com.yumo233.worldbox.entity.RealmSoldier::onAttributes);
        ENTITY_TYPES.register(modEventBus);
        // 实体类型必须在这里就把类初始化烧掉：类初始化是懒的，拖到 EntityAttributeCreationEvent
        // 才触发的话，那时 RegisterEvent 已经结束，DeferredRegister 会拒绝新登记（模组加载直接失败）。
        com.yumo233.worldbox.entity.ResidentEntityTypes.bootstrap();
        modEventBus.addListener(com.yumo233.worldbox.entity.ResidentAttributes::onEntityAttributeCreation);
        // 野兽实体类型（ADR 0024）：和居民同一条规矩，类初始化必须在这里烧掉，属性在同一处补齐。
        com.yumo233.worldbox.entity.CreatureEntityTypes.bootstrap();
        modEventBus.addListener(com.yumo233.worldbox.entity.CreatureAttributes::onEntityAttributeCreation);

        // 沙盘的区块生成器（worldbox:sandbox，继承原版噪声生成器，只把棋盘外改成虚空）
        WorldBoxWorldgen.CHUNK_GENERATORS.register(modEventBus);

        // 自己的网络包：服务端把沙盘高度图切片发给客户端（RegisterPayloadHandlersEvent）
        modEventBus.addListener(WorldBoxNetwork::onRegisterPayloads);
        // item 97：事件日志面板的清空包（单独一个 registrar，因为 far/** 这一轮不许碰）
        modEventBus.addListener(com.yumo233.worldbox.net.EventLogNetwork::onRegisterPayloads);
        // 对局设置界面：按钮动作（C→S）+ 对局界面状态（S→C），同样单开一个 registrar
        modEventBus.addListener(com.yumo233.worldbox.net.GameSetupNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.RealmQuestionNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.PlayerToolsNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.ColonySurveyNetwork::onRegisterPayloads);
        // 外交面板（Item 123）：面板动作（C→S）+ 信箱 / 联盟 / 回执（S→C），单开一个 registrar
        modEventBus.addListener(com.yumo233.worldbox.net.DiplomacyNetwork::onRegisterPayloads);
        // 上帝面板（Item 200）：面板按钮（C→S）+ 执行回话（S→C），单开一个 registrar
        modEventBus.addListener(com.yumo233.worldbox.net.GodActionNetwork::onRegisterPayloads);
        // Item 249：上帝面板显示设置栏的界面开关包（C→S），单开一个 registrar
        modEventBus.addListener(com.yumo233.worldbox.net.SimUiFlagNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.CommandReceiptNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.MissionNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.CivicNetwork::onRegisterPayloads);
        modEventBus.addListener(com.yumo233.worldbox.net.CityTrendNetwork::onRegisterPayloads);

        // Register ourselves for server and other game events we are interested in.
        // Note that this is necessary if and only if we want *this* class (WorldBoxMod) to respond directly to events.
        // Do not add this line if there are no @SubscribeEvent-annotated functions in this class, like onServerStarting() below.
        NeoForge.EVENT_BUS.register(this);
        // 沙盘：整块强制加载 + 边界镶边（监听 ChunkEvent.Load / ServerTickEvent 等，全是静态方法）
        NeoForge.EVENT_BUS.register(SandboxChunkManager.class);
        // 沙盘边界卫生：周期清理棋盘外漏出的岩浆/水（Item 434，ServerTickEvent.Post 里小步推进）
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.sandbox.SandboxHygiene.class);
        // /worldbox enter|leave|god|info（RegisterCommandsEvent）
        NeoForge.EVENT_BUS.register(WorldBoxCommands.class);
        // 模拟核心：ServerTickEvent.Post 里推进 /worldbox sim 的数据（静态方法，挂 NeoForge 总线）
        NeoForge.EVENT_BUS.register(SimHost.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.CivicWork.class);
        // 建高度图的端口实现（ADR 0027 第 2 节 far 行）：sim 只认 SimTerrainSource，具体怎么建图由 far 定
        SimHost.setTerrainSourceFactory(HeightmapTerrainSource::new);
        // 对局规则端口（ADR 0027 第 2 节 game 行）：规则是热项，game 侧每次现读，sim 只认 SimRuleSet
        SimHost.setRuleSetFactory(GameRuleSet::new);
        // 沙盘维度键 / 环境 / 存档端口（ADR 0027 第 2 节 sandbox 行）：维度归 SimHost 持有，参数与存档走端口
        SimHost.setSandboxDimension(SandboxDimension.KEY);
        SimHost.setEnvironmentFactory(SandboxEnvironment::new);
        SimHost.setStoreFactory(SandboxSimStore::new);
        // Item 433 S7：模拟每次落盘时同一刻把方块账本也写下去，崩服后两份存档不会错位
        SimHost.setLedgerSaveHook(CityBuilder::saveLedgerNow);
        SimHost.setMaterialImporter(CityBuilder::importLegacyMaterials);
        SimHost.setHousingSurvey(CityBuilder::finishedHomes);
        SimHost.setCropGrowth(FarmProduction::growDay);
        // 日结算事件端口（ADR 0027 第 2 节 advisor 行）：带条件待办的执行与通知归 advisor，sim 只回调
        SimHost.setEventSinkFactory(AdvisorEventSink::new);
        // 根目录配置端口（ADR 0027 第 2 节根目录 Config 行）：只存实例不取值，Config 是静态注册表，真用到时才现读
        SimHost.setSettings(new ConfigSimSettings());
        SimHost.setSettleDistanceChanged(SetupSyncService::pushGrid);
        // 对局状态机：ServerTickEvent.Pre 里压暂停 / 检查时长上限与王国存活
        com.yumo233.worldbox.net.TrialServer.setLifecycle(new com.yumo233.worldbox.game.TrialOpening());
        NeoForge.EVENT_BUS.register(GameService.class);
        // 城市建造器（M3）：同一 tick 里读模拟数字 → 分帧铺方块；注册在 SimHost 之后，读到的是本 tick 已推进的状态
        NeoForge.EVENT_BUS.register(CityBuilder.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.IntercityWorks.class);
        // GameTest 的 tick 级看门狗（安全网）：GameTest 超时是 tick 口径，server 线程卡在一条 tick 里时
        // 那个超时永远触发不了，只能靠这道墙钟闸把卡死变成秒级失败 + 带线程栈的日志。只在 GameTestServer 上生效
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.gametest.GameTestTickWatchdog.class);
        // 模拟状态同步（M4）：给沙盘里的客户端发 SimSnapshot（ServerTickEvent.Post，有变化才发）
        NeoForge.EVENT_BUS.register(SimSyncService.class);
        // 选点栅格同步（M6）：进沙盘 / 进选点模式时给客户端发合法性栅格（一次性，不常推）
        NeoForge.EVENT_BUS.register(SetupSyncService.class);
        // 对局界面状态同步：ServerTickEvent.Pre 里查「状态指纹」，变了就给所有人推一份
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.game.GameUiSyncService.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.net.MissionServer.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.net.CivicNetwork.class);
        // 外交面板数据（Item 123）：倒计时 / 过期公告 / 定时推面板，以及「玩家自己王国」的解析
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.net.DiplomacyService.class);
        // 居民实体层（Item 110 B4）：每秒扫一次活跃集，生成 / 回收真身，压 residentEntityCap 上限
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.ResidentEntityService.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.BattleTicker.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.RealmSoldier.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.net.RealmQuestionServer.class);
        // 居民死亡记账（Item 110 B3）：LivingDeathEvent → 死因 / 凶手进账本、名册摘人、人口 -1
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.ResidentDeathHandler.class);
        // 野兽实体层（ADR 0024）：每秒扫一次活跃集，生成 / 回收真身、压同屏上限，并把真身摆到模拟坐标上
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.CreatureEntityService.class);
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.TimberRegrowth.class);
        // 沙盘独立管理自然生成。
        NeoForge.EVENT_BUS.register(com.yumo233.worldbox.entity.VanillaThreatService.class);

        // Register the item to a creative tab
        modEventBus.addListener(this::addCreative);

        // 通用项包含服务端模拟参数；客户端规格包含各玩家自己的镜头与画面偏好。
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        modContainer.registerConfig(ModConfig.Type.CLIENT, Config.CLIENT_SPEC);
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        // Some common setup code
        LOGGER.info("HELLO FROM COMMON SETUP");
    }

    // Add the example block item to the building blocks tab
    private void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.BUILDING_BLOCKS) {
            event.accept(EXAMPLE_BLOCK_ITEM);
        }
    }

    // You can use SubscribeEvent and let the Event Bus discover methods to call
    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        // Do something when the server starts
        LOGGER.info("HELLO from server starting");
    }
}
