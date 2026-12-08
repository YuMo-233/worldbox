package com.yumo233.worldbox.entity;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * 骷髅居民（Item 110 B1）。
 *
 * <p>外形走原版 {@code ModelLayers.SKELETON} + 骷髅贴图，站姿正常（原版骷髅本来就不伸胳膊）。
 * 同样不是 {@code AbstractSkeleton}：不射箭、不晒伤、不被狼追。</p>
 */
public class SkeletonResident extends AbstractResident {

    public SkeletonResident(EntityType<? extends SkeletonResident> type, Level level) {
        super(type, level);
        this.setRaceKey(RaceProfile.SKELETON.key());
    }
}
