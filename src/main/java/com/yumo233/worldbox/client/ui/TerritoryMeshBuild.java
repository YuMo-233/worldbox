package com.yumo233.worldbox.client.ui;

/** 记录领土几何的构建结果，包括没有顶点的结果。 */
public final class TerritoryMeshBuild {
    private boolean built;
    private long signature;
    private Object surface;
    private long startedAtMillis;

    public boolean shouldRebuild(long nextSignature, Object nextSurface, boolean hasMesh,
                                 long nowMillis, long intervalMillis) {
        boolean inputsChanged = signature != nextSignature || surface != nextSurface;
        return !built || (inputsChanged && (!hasMesh || nowMillis - startedAtMillis >= intervalMillis));
    }

    public void remember(long signature, Object surface, long startedAtMillis) {
        this.signature = signature;
        this.surface = surface;
        this.startedAtMillis = startedAtMillis;
        built = true;
    }

    public void clear() {
        built = false;
        surface = null;
    }
}
