package com.yumo233.worldbox.client.far;

import com.yumo233.worldbox.WorldBoxMod;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/**
 * 把「资源重载 → 重算贴图平均色」挂进客户端事件总线。
 *
 * <p>远景像素风后处理着色器每次加载（含 F3+T 资源重载）都会重注册，正好在这里把
 * {@link BlockAverageColors} 标脏；下一帧渲染时 {@code ensure()} 会按新贴图集重算并装进
 * {@link com.yumo233.worldbox.far.VoxelFarColors}。着色器 uniform 也在那一次读取里更新。</p>
 *
 * <p>只订阅 {@link RegisterShadersEvent} 是因为它恰好在<b>资源就绪之后、着色器之前</b>触发，
 * 此时贴图集已经重建好，算出来的平均色是新的。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class VoxelFarColorLoader {

    private VoxelFarColorLoader() {}

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        BlockAverageColors.invalidate();
    }
}
