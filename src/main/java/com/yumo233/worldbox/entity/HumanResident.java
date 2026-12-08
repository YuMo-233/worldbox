package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * 人类居民（Item 110 B1）。
 *
 * <p>外形走原版玩家宽臂模型 {@code ModelLayers.PLAYER} + Steve 贴图——B2 才换成「按名字哈希
 * 挑皮肤 / 玩家 SDK 皮肤」，这期先把实体路径打通。行为同 {@link AbstractResident}：
 * 不挂原版 goal，站着等 B2 的 AI。</p>
 */
public class HumanResident extends AbstractResident {

    public HumanResident(EntityType<? extends HumanResident> type, Level level) {
        super(type, level);
        // 默认种族键让 `summon worldbox:human_resident` 不带 NBT 时也能查表；读档时会被 NBT 覆盖。
        this.setRaceKey(RaceProfile.HUMAN.key());
    }
}
