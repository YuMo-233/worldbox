package com.yumo233.worldbox.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 视角状态机的 GameTest（工单 §8 的 G41 / G43 / G44 / G45 里能在服务端判的那几款）。
 *
 * <p>为什么要有这个类：G42（真客户端里数 {@code renderSectionLayer} 的 cancel 次数）和 G43 的观感
 * 只能在真客户端里看，但同一份判据里「近景段不藏真方块、俯瞰段才藏」「V/量化/接缝全从同一个 progress
 * 派生」这几条是纯数据，服务端也能判。这里就把它们钉死，免得客户端取证漏一条就整条门禁说不清。</p>
 *
 * <p>两个用例分两个 batch（{@code viewstateA} / {@code viewstateB}）：同 batch 的用例在同一世界里
 * 同帧跑，{@link ViewState} 是单例，同 batch 会互相踩。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ViewStateGameTest {

    /**
     * G43 的服务端半边 + G42 的判据：近景段真方块地形层必须<strong>照画</strong>，世界里真实存在
     * 方块、方块实体（箱子 / 告示牌）和实体；只有俯瞰段（progress 满 1 且不在渐变）才藏。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "viewstateA")
    public static void nearSegmentKeepsRealBlocksAndBlockEntities(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            helper.fail("沙盘维度没建起来，G43 判不了");
            return;
        }

        // ---- 真方块 + 方块实体：在地上摆一排石头 / 箱子 / 告示牌，再读回来 ----
        int x = 512;
        int z = 512;
        sandbox.getChunk(x >> 4, z >> 4); // 先把区块顶上来，免得 setBlock 落空
        pumpChunks(sandbox);
        int top = clampHeight(sandbox, x, z);
        BlockPos stone = new BlockPos(x, top, z);
        BlockPos chestPos = stone.above();
        BlockPos signPos = chestPos.above();
        sandbox.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
        sandbox.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        sandbox.setBlockAndUpdate(signPos, Blocks.OAK_SIGN.defaultBlockState());
        pumpChunks(sandbox);

        if (sandbox.getBlockState(chestPos).getBlock() != Blocks.CHEST) {
            helper.fail("真方块没落地：(" + x + "," + chestPos.getY() + "," + z + ") 不是箱子");
            return;
        }
        BlockEntity chestBe = sandbox.getBlockEntity(chestPos);
        BlockEntity signBe = sandbox.getBlockEntity(signPos);
        if (!(chestBe instanceof ChestBlockEntity)) {
            helper.fail("箱子没有方块实体：读到 " + chestBe);
            return;
        }
        if (!(signBe instanceof SignBlockEntity)) {
            helper.fail("告示牌没有方块实体：读到 " + signBe);
            return;
        }

        // ---- 实体：丢一颗钻石，近景段必须能被数到 ----
        ItemEntity drop = new ItemEntity(sandbox, x + 0.5, top + 2.0, z + 0.5, new ItemStack(Items.DIAMOND));
        drop.setNoGravity(true);
        sandbox.addFreshEntity(drop);
        pumpChunks(sandbox);
        AABB box = new AABB(x - 8, top - 16, z - 8, x + 8, top + 16, z + 8);
        if (sandbox.getEntitiesOfClass(ItemEntity.class, box).isEmpty()) {
            helper.fail("实体没进世界：掉落物数不到");
            return;
        }

        // ---- 近景段 / 俯瞰段的藏真方块判据 ----
        SandboxParams params = SandboxParams.get();
        double sea = params.seaLevel();
        ViewState view = ViewState.get();
        view.forget();
        view.clearForce();

        long t = 1_000_000L;
        view.update(sea + 20.0, t); // 按高度定初始态：近景，不播渐变
        if (view.phase() != ViewState.Phase.NEAR) {
            helper.fail("低高度开局应该是近景，实际 " + view.phase());
            return;
        }
        if (view.shouldHideRealBlocks()) {
            helper.fail("近景段把真方块藏了：progress=" + view.progress());
            return;
        }

        view.force(ViewState.Phase.OVERVIEW);
        view.update(sea + 300.0, t + 50L);       // 起渐变
        view.update(sea + 300.0, t + 50L + 400L); // 300 ms 渐变走完
        if (view.phase() != ViewState.Phase.OVERVIEW || view.transitioning()) {
            helper.fail("俯瞰没切稳：state=" + view.phase() + " transitioning=" + view.transitioning());
            return;
        }
        if (!view.shouldHideRealBlocks()) {
            helper.fail("俯瞰段没藏真方块：progress=" + view.progress());
            return;
        }

        view.clearForce();
        view.forget();
        LOGGER.info("[worldbox] G43 服务端半边：箱子/告示牌方块实体、掉落物都在；近景不藏真方块、俯瞰藏");
        helper.succeed();
    }

    /**
     * G41 / G44 / G45 的服务端判据：同一个 {@code progress} 必须同时决定 scale、量化、格宽、接缝，
     * 且端点值与工单写死的数一致（近景 0.6R / 0.15 / V=1 / scale 1 / 量化 0，俯瞰 -1e6 / 0 / V=4 / scale 4 / 量化 1）。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "viewstateB")
    public static void everyDerivedValueFollowsOneProgress(GameTestHelper helper) {
        SandboxParams params = SandboxParams.get();
        double sea = params.seaLevel();
        float radius = 192.0f;
        ViewState view = ViewState.get();
        view.forget();
        view.clearForce();
        long t = 2_000_000L;
        view.update(sea + 20.0, t);

        // ---- 近景端点 ----
        ViewState.Snapshot near = view.snapshot(t + 10L, radius);
        if (Math.abs(near.progress() - 0.0f) > 1e-4f) {
            helper.fail("近景 progress 应为 0，实际 " + near.progress());
            return;
        }
        if (near.gridWidth() != ViewState.NEAR_GRID || near.pixelScale() != ViewState.SCALE_NEAR
                || Math.abs(near.quantize()) > 1e-4f) {
            helper.fail("近景派生值不对：V=" + near.gridWidth() + " scale=" + near.pixelScale()
                    + " 量化=" + near.quantize());
            return;
        }
        float expectNearSeam = SeamMask.fadeStart(radius);
        if (Math.abs(near.seamStart() - expectNearSeam) > 1e-3f
                || Math.abs(near.sinkDepth() - SeamMask.SINK_DEPTH) > 1e-4f) {
            helper.fail("近景接缝不对：SeamStart=" + near.seamStart() + "（应 " + expectNearSeam
                    + "）SinkDepth=" + near.sinkDepth());
            return;
        }

        // ---- 中段：渐变一半时所有派生值都还得是这个 progress 的函数 ----
        view.force(ViewState.Phase.OVERVIEW);
        view.update(sea + 300.0, t + 100L);
        view.update(sea + 300.0, t + 250L); // 150 ms，渐变一半
        ViewState.Snapshot mid = view.snapshot(t + 250L, radius);
        if (!mid.transitioning() || mid.progress() <= 0.05f || mid.progress() >= 0.95f) {
            helper.fail("渐变中段 progress 不合理：" + mid.progress() + " transitioning=" + mid.transitioning());
            return;
        }
        float p = mid.progress();
        int wantGrid = p >= 0.5f ? ViewState.OVERVIEW_GRID : ViewState.NEAR_GRID;
        int wantScale = Math.max(ViewState.SCALE_NEAR,
                Math.min(ViewState.SCALE_OVERVIEW,
                        ViewState.SCALE_NEAR + Math.round((ViewState.SCALE_OVERVIEW - ViewState.SCALE_NEAR) * p)));
        float wantSeam = expectNearSeam + (ViewState.SEAM_OFF - expectNearSeam) * p;
        float wantSink = SeamMask.SINK_DEPTH * (1.0f - p);
        if (mid.gridWidth() != wantGrid || mid.pixelScale() != wantScale
                || Math.abs(mid.quantize() - p) > 1e-4f
                || Math.abs(mid.seamStart() - wantSeam) > 1e-2f
                || Math.abs(mid.sinkDepth() - wantSink) > 1e-4f) {
            helper.fail("渐变中派生值没跟着进度走：V=" + mid.gridWidth() + "/" + wantGrid
                    + " scale=" + mid.pixelScale() + "/" + wantScale
                    + " 量化=" + mid.quantize() + "/" + p
                    + " Seam=" + mid.seamStart() + "/" + wantSeam
                    + " Sink=" + mid.sinkDepth() + "/" + wantSink);
            return;
        }
        if (mid.hideRealBlocks()) {
            helper.fail("渐变途中就藏了真方块（应从 progress 满 1 且静止才开始藏）");
            return;
        }

        // ---- 俯瞰端点 ----
        view.update(sea + 300.0, t + 250L + 400L);
        ViewState.Snapshot over = view.snapshot(t + 700L, radius);
        if (Math.abs(over.progress() - 1.0f) > 1e-4f || over.transitioning()) {
            helper.fail("俯瞰没到端点：progress=" + over.progress() + " transitioning=" + over.transitioning());
            return;
        }
        if (over.gridWidth() != ViewState.OVERVIEW_GRID || over.pixelScale() != ViewState.SCALE_OVERVIEW
                || Math.abs(over.quantize() - 1.0f) > 1e-4f) {
            helper.fail("俯瞰派生值不对：V=" + over.gridWidth() + " scale=" + over.pixelScale()
                    + " 量化=" + over.quantize());
            return;
        }
        if (over.seamStart() > -1.0e5f || Math.abs(over.sinkDepth()) > 1e-6f) {
            helper.fail("俯瞰接缝不对：SeamStart=" + over.seamStart() + "（应 ≤-1e5）SinkDepth="
                    + over.sinkDepth() + "（应 0）");
            return;
        }
        if (!over.hideRealBlocks()) {
            helper.fail("俯瞰段该藏真方块");
            return;
        }

        view.clearForce();
        view.forget();
        LOGGER.info("[worldbox] G41/G44/G45 服务端判据：近景 SeamStart={} SinkDepth={} V={} scale={} 量化={}；"
                        + "俯瞰 SeamStart={} SinkDepth={} V={} scale={} 量化={}",
                String.format(java.util.Locale.ROOT, "%.2f", near.seamStart()),
                String.format(java.util.Locale.ROOT, "%.3f", near.sinkDepth()),
                near.gridWidth(), near.pixelScale(), near.quantize(),
                String.format(java.util.Locale.ROOT, "%.2f", over.seamStart()),
                String.format(java.util.Locale.ROOT, "%.3f", over.sinkDepth()),
                over.gridWidth(), over.pixelScale(), over.quantize());
        helper.succeed();
    }

    /**
     * Item 88 / G102：{@code /worldbox view force} 必须<strong>跨维度失效</strong>。
     *
     * <p>换维度 / 重进世界时 {@code ViewStateClient} 每帧调 {@link ViewState#forget()}，
     * 所以 forget 就是「换维度」这条通路。原来的 forget 只重置进度、不清 forced，
     * 于是一条调试脚本发下去的 {@code force overview} 会粘着玩家进下一个世界：
     * 相机在海平面上 3.6 格、本该判近景（scale 1、接缝 0.6R、真方块照画），
     * 却按 forced 继续跑俯瞰——真方块被藏、精灵按 4 倍格宽画，屏幕上就是一片巨大的像素房子。</p>
     *
     * <p>单独占一个 batch：{@link ViewState} 是单例，同 batch 会互相踩。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "viewstateC")
    public static void forcedViewDoesNotSurviveADimensionChange(GameTestHelper helper) {
        SandboxParams params = SandboxParams.get();
        double sea = params.seaLevel();
        float radius = 192.0f;
        ViewState view = ViewState.get();
        view.forget();
        view.clearForce();

        long t = 3_000_000L;
        // 上一个世界：脚本把视角按成俯瞰并跑满（真方块藏了）
        view.update(sea + 20.0, t);
        view.force(ViewState.Phase.OVERVIEW);
        view.update(sea + 300.0, t + 50L);
        view.update(sea + 300.0, t + 50L + 400L);
        if (view.phase() != ViewState.Phase.OVERVIEW || !view.shouldHideRealBlocks()) {
            helper.fail("前置没成立：force overview 后没切到俯瞰，state=" + view.phase()
                    + " progress=" + view.progress());
            return;
        }

        // 换维度：ViewStateClient 在别的维度每帧走的就是 forget()
        view.forget();
        if (view.forced() != null) {
            helper.fail("换维度后 forced 还挂着：" + view.forced() + "（下一个维度会被继续按住）");
            return;
        }

        // 新维度：相机在海平面上 3.6 格（工单现场的 69.6 / 海平面 66）
        view.update(sea + 3.6, t + 1000L);
        ViewState.Snapshot fresh = view.snapshot(t + 1000L, radius);
        if (fresh.phase() != ViewState.Phase.NEAR || Math.abs(fresh.progress()) > 1e-4f) {
            helper.fail("新维度按高度应判近景，实际 " + fresh.phase() + " progress=" + fresh.progress());
            return;
        }
        if (fresh.forced() != null) {
            helper.fail("新维度 snapshot 里 forced 还是 " + fresh.forced());
            return;
        }
        if (fresh.pixelScale() != ViewState.SCALE_NEAR || fresh.gridWidth() != ViewState.NEAR_GRID) {
            helper.fail("新维度精灵档位不对：scale=" + fresh.pixelScale() + "（应 1）V=" + fresh.gridWidth()
                    + "（应 1）");
            return;
        }
        if (Math.abs(fresh.seamStart() - SeamMask.fadeStart(radius)) > 1e-3f) {
            helper.fail("新维度接缝没回近景值：SeamStart=" + fresh.seamStart()
                    + "（应 " + SeamMask.fadeStart(radius) + "）");
            return;
        }
        if (fresh.hideRealBlocks() || ViewState.HIDE_REAL_BLOCKS) {
            helper.fail("新维度还在藏真方块：近景段必须照画（这就是巨大像素房子的成因）");
            return;
        }

        // 清 force 不等于废掉视角档：同一个新维度里相机升高，照样按高度判成俯瞰
        view.update(sea + 300.0, t + 2000L);
        holdFrames(view, sea + 300.0, t + 2001L, t + 2400L);
        view.update(sea + 300.0, t + 2700L);
        if (view.phase() != ViewState.Phase.OVERVIEW) {
            helper.fail("高处该正常切俯瞰，实际 " + view.phase() + " progress=" + view.progress());
            return;
        }

        view.clearForce();
        view.forget();
        LOGGER.info("[worldbox] Item 88：force 跨维度失效——换维度后按高度重判 NEAR（scale={} V={} SeamStart={}），"
                        + "升高后仍能正常切俯瞰", fresh.pixelScale(), fresh.gridWidth(),
                String.format(java.util.Locale.ROOT, "%.2f", fresh.seamStart()));
        helper.succeed();
    }

    /** 站着不动喂若干帧（服务端侧没有真时钟，只能手动推进时间戳）。 */
    private static void holdFrames(ViewState view, double cameraY, long from, long to) {
        for (long now = from; now <= to; now++) {
            view.update(cameraY, now);
        }
    }

    // ------------------------------------------------------------ 小工具

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("worldbox-gametest");

    private static void pumpChunks(ServerLevel level) {
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < 100_000) {
            // 排空主线程排队任务
        }
    }

    private static int clampHeight(ServerLevel level, int x, int z) {
        int height = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
        int min = level.getMinBuildHeight() + 8;
        int max = level.getMaxBuildHeight() - 16;
        return Math.max(min, Math.min(max, height));
    }
}