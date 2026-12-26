package com.yumo233.worldbox.mixin;

import java.util.Collection;

import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.TestFunction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.yumo233.worldbox.gametest.GameTestFilter;

/**
 * Item 686：在 {@code GameTestRegistry.getAllTestFunctions()} 的返回值上做定向裁剪。
 *
 * <p>为什么拦这里：headless 的 {@code net.minecraft.server.Main} 在 gametest 模式下
 * 直接 {@code GameTestServer.create(..., GameTestRegistry.getAllTestFunctions(), ...)}，
 * 中途没有按 batch/类名裁剪的口子；返回处是唯一一个能同时覆盖「取用例 → 交给服务器」
 * 这条链、又不改判据的注入点。</p>
 *
 * <p>不传 {@code -Dgametest.filter} 时 {@link GameTestFilter#apply} 原样返回，
 * 与改动前行为完全一致。</p>
 */
@Mixin(GameTestRegistry.class)
public abstract class GameTestRegistryMixin {

    @Inject(method = "getAllTestFunctions", at = @At("RETURN"), cancellable = true)
    private static void worldbox$filterTestFunctions(CallbackInfoReturnable<Collection<TestFunction>> cir) {
        cir.setReturnValue(GameTestFilter.apply(cir.getReturnValue()));
    }
}
