package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentWorksitesGameTest {
    @GameTest(template = "empty", batch = "resident_work_farm")
    public static void harvest_replants_once_without_drops(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos crop = helper.absolutePos(new BlockPos(1, 2, 1));
        CropBlock wheat = (CropBlock) Blocks.WHEAT;
        level.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop, wheat.getStateForAge(wheat.getMaxAge()), Block.UPDATE_ALL);

        helper.assertTrue(FarmProduction.take(level, crop) == 6, "一株成熟小麦收六份粮");
        helper.assertTrue(level.getBlockState(crop) == wheat.getStateForAge(0), "只留下幼苗");
        helper.assertTrue(FarmProduction.take(level, crop) == 0, "同一株幼苗无法重复收割");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(crop).inflate(1)).isEmpty(),
                "收成入账后无额外掉落");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_work_farm")
    public static void real_field_yields_after_four_days_and_stops_when_dismantled(GameTestHelper helper) {
        helper.assertTrue(FarmProduction.averageDailyYield(56) == 84, "两块满田的选址估算为日均84粮");
        var level = helper.getLevel();
        BlockPos crop = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos water = crop.east().below();
        BlockPos canal = crop.south().below();
        var field = new CityLayout.FarmSlot(0, crop.getX() - 1, crop.getZ() - 1, 3, 5, crop.getY(), water);
        CropBlock wheat = (CropBlock) Blocks.WHEAT;
        level.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop, wheat.getStateForAge(0), Block.UPDATE_ALL);
        level.setBlock(water, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(canal, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop.west(), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_ALL);
        helper.runAfterDelay(4, () -> {
            helper.assertTrue(FarmProduction.waterPresent(level, water), "实际水源已就位");
            boolean canalPresent = FarmProduction.hasCanalWater(level, field, crop.getX(), canal.getZ());
            helper.assertTrue(canalPresent, "现场渠水在作物灌溉范围内");
            level.setBlock(crop, wheat.getStateForAge(0), Block.UPDATE_ALL);
            for (int day = 1; day < 4; day++) {
                helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent) == 0, "幼苗不能产粮");
                helper.assertTrue(wheat.getAge(level.getBlockState(crop)) == day * 2, "每天推进两级苗龄");
            }
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent, false) == 0
                    && wheat.isMaxAge(level.getBlockState(crop)), "第四天日结只让小麦成熟");
            helper.assertTrue(FarmProduction.reap(level, crop) == 6 && level.getBlockState(crop).isAir(),
                    "实体收麦取得六份粮和一个可核对的来源格");
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent, false) == 0
                    && FarmProduction.reap(level, crop) == 0, "同一格日结与实体收麦都不能重复入账");
            helper.assertTrue(FarmProduction.plant(level, field, crop), "采过的空田重新播下新麦");
            level.setBlock(canal, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(FarmProduction.waterPresent(level, water), "填渠后天然水源仍存在");
            boolean blockedCanal = FarmProduction.hasCanalWater(level, field, crop.getX(), canal.getZ());
            helper.assertTrue(!blockedCanal && FarmProduction.growAndHarvest(level, crop, blockedCanal) == 0
                    && wheat.getAge(level.getBlockState(crop)) == 0, "填掉全部近处渠水时幼苗不推进");
            level.setBlock(water, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(!FarmProduction.waterPresent(level, water), "移除水源立即失效");
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, false) == 0
                    && wheat.getAge(level.getBlockState(crop)) == 0, "断水时幼苗不推进");
            level.setBlock(crop.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, true) == 0, "拆毁后无产出");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "resident_work_cook")
    public static void cooking_spends_surplus_only_after_serving(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos fire = helper.absolutePos(new BlockPos(1, 2, 1));
        var stove = Blocks.CAMPFIRE.defaultBlockState();
        level.setBlock(fire.below(), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(fire, stove, Block.UPDATE_ALL);
        var city = new City(1, 1, fire.getX(), fire.getZ(), "试验城", 10, 22, 70, 0, 0);
        var site = new ResidentWorksites.Site(fire.east(), fire);

        helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 22, "两日口粮不得扣除");
        city.food = 26;
        helper.assertTrue(ResidentWorksites.cook(level, city, site) && city.food == 23, "出炉后扣三份余粮");
        var servings = level.getEntitiesOfClass(ItemEntity.class, new AABB(site.feet()).inflate(1),
                item -> item.getItem().is(Items.BREAD));
        try {
            helper.assertTrue(servings.size() == 1 && servings.getFirst().getItem().getCount() == 1, "只出炉一份面包");
            helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 23, "未拾取时不能堆第二份");
        } finally {
            servings.forEach(ItemEntity::discard);
        }
        level.setBlock(fire, stove.setValue(CampfireBlock.LIT, false), Block.UPDATE_ALL);
        helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 23, "灭火后不做饭或扣粮");
        helper.succeed();
    }
}
