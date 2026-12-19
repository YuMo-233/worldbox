package com.yumo233.worldbox.audio;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 瀑布环境音的两个声音事件（Item 427），对应 {@code assets/worldbox/sounds.json} 里的同名键。
 *
 * <p>不新增任何音频文件：{@link #WATERFALL_BRIGHT} 复用原版雨声 {@code ambient/weather/rain*}，
 * {@link #WATERFALL_DARK} 复用原版水下环境音 {@code ambient/underwater/underwater_ambience}。
 * 近处听亮层（雨声），走远后交叉淡到暗层（闷闷的水下声），用来近似低通。</p>
 */
public final class WorldBoxSounds {

    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(Registries.SOUND_EVENT, WorldBoxMod.MODID);

    /** 亮层：水声清脆的那一层（原版雨声）。 */
    public static final DeferredHolder<SoundEvent, SoundEvent> WATERFALL_BRIGHT =
            SOUND_EVENTS.register("waterfall_bright",
                    () -> SoundEvent.createVariableRangeEvent(
                            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "waterfall_bright")));

    /** 暗层：水声发闷的那一层（原版水下环境音）。 */
    public static final DeferredHolder<SoundEvent, SoundEvent> WATERFALL_DARK =
            SOUND_EVENTS.register("waterfall_dark",
                    () -> SoundEvent.createVariableRangeEvent(
                            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "waterfall_dark")));

    private WorldBoxSounds() {
    }
}
