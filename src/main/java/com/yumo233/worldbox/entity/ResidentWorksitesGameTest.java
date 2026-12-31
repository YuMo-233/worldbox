package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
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

        helper.assertTrue(ResidentWorksites.harvest(level, crop), "成熟小麦可收割");
        helper.assertTrue(level.getBlockState(crop) == wheat.getStateForAge(0), "只留下幼苗");
        helper.assertTrue(!ResidentWorksites.harvest(level, crop), "同一株幼苗无法重复收割");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(crop).inflate(1)).isEmpty(),
                "日结已计产粮，近景无额外掉落");
        helper.succeed();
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
