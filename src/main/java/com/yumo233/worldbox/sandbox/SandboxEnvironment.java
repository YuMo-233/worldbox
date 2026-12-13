package com.yumo233.worldbox.sandbox;

import net.minecraft.server.level.ServerLevel;

import com.yumo233.worldbox.sim.SimEnvironment;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * {@link SimEnvironment} 的 sandbox 侧实现（ADR 0027 第 2 节 sandbox 行）。
 *
 * <p>棋盘参数是全局项（服务端启动时由 {@link SandboxChunkManager} 按配置刷新
 * {@link SandboxParams#get()}），所以每个访问器都现读一次、不缓存：换了尺寸之后必须
 * 立刻读到新的，缓存一份就会和下界/传送门那边算出来的棋盘对不上。</p>
 *
 * <p>种子只给地形生成器里那一份原值（{@link SandboxChunkGenerator#effectiveSeed}）。
 * 把它再混成「模拟种子」是 sim 侧的事（{@code SimRules#mix}），本类不替它做这个决定 ——
 * 端口 javadoc 说的就是这个原值。</p>
 */
public final class SandboxEnvironment implements SimEnvironment {

    private final ServerLevel level;

    public SandboxEnvironment(ServerLevel level) {
        this.level = level;
    }

    @Override
    public int size() {
        return SandboxParams.get().size();
    }

    @Override
    public int seaLevel() {
        return SandboxParams.get().seaLevel();
    }

    @Override
    public long seed() {
        return SandboxChunkGenerator.effectiveSeed(this.level);
    }
}
