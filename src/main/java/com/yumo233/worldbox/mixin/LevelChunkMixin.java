package com.yumo233.worldbox.mixin;

import com.yumo233.worldbox.sandbox.SandboxTreeIndex;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {
    /** 覆盖普通放置、破坏、恢复及流体等写入，等方块和高度图都更新后再登记。 */
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void worldbox$trackSurfaceChange(BlockPos pos, BlockState state, boolean moved,
                                             CallbackInfoReturnable<BlockState> callback) {
        if (callback.getReturnValue() != null) {
            SandboxTreeIndex.surfaceChanged((LevelChunk) (Object) this, pos);
        }
    }
}
