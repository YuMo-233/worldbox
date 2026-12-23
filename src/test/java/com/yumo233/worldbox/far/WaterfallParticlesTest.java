package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 426 瀑布粒子池的验收测试：硬上限永不增长 / 超上限复用最老粒子 / 确定性 /
 * 四类都能生成 / 透明度随落差衰减（425 口径）/ 粒子留在水幕附近。
 */
class WaterfallParticlesTest {
    private static final int SEA = 66;
    private static final int BOARD = 1024;
    private static final float DT = 1.0f / 60.0f;

    private static WaterfallParticles pool() {
        WaterfallParticles p = new WaterfallParticles();
        p.configure(SEA, BOARD);
        return p;
    }

    @Test
    void capIsHardConstantAndNeverExceeded() {
        assertEquals(2000, WaterfallParticles.MAX_PARTICLES, "粒子池硬上限应是写死的 2000");
        WaterfallParticles p = pool();
        assertEquals(2000, p.capacity());
        for (int frame = 0; frame < 7200; frame++) {
            p.update(DT);
            assertTrue(p.activeCount() <= WaterfallParticles.MAX_PARTICLES,
                    "粒子数绝不能超过硬上限，第 " + frame + " 帧：" + p.activeCount());
        }
    }

    @Test
    void poolSaturatesAtCapAndKeepsWorking() {
        WaterfallParticles p = pool();
        int max = 0;
        for (int frame = 0; frame < 7200; frame++) {
            p.update(DT);
            max = Math.max(max, p.activeCount());
        }
        assertEquals(WaterfallParticles.MAX_PARTICLES, max, "跑满 2 分钟后池子应填到硬上限");
        assertTrue(p.activeCount() >= WaterfallParticles.MAX_PARTICLES - 60,
                "稳态后粒子数应贴着上限，帧 " + p.activeCount());
    }

    @Test
    void overCapSpawnsReuseOldestInsteadOfGrowing() {
        WaterfallParticles p = pool();
        // 填到上限：四类合计 26/帧，头 33 帧没有粒子消亡、之后消亡也追不上发射，池子必然打满。
        for (int frame = 0; frame < 100; frame++) {
            p.update(DT);
        }
        assertEquals(WaterfallParticles.MAX_PARTICLES, p.activeCount(), "应当已打满硬上限");
        int oldest = 0;
        for (int i = 1; i < p.capacity(); i++) {
            if (p.activeAt(i) && p.stampAt(i) < p.stampAt(oldest)) {
                oldest = i;
            }
        }
        int oldStamp = p.stampAt(oldest);
        // 继续跑：池满后的新粒子只能复用已有槽位，序号推进、总数不涨。
        for (int frame = 0; frame < 200; frame++) {
            p.update(DT);
            assertTrue(p.activeCount() <= WaterfallParticles.MAX_PARTICLES);
        }
        assertTrue(p.stampAt(oldest) > oldStamp, "最老的粒子槽位应被复用（生成序号推进）");
        assertEquals(WaterfallParticles.MAX_PARTICLES, p.capacity(), "容量必须永不增长");
    }

    @Test
    void deterministicSameSeedSameSequence() {
        WaterfallParticles a = pool();
        WaterfallParticles b = pool();
        for (int frame = 0; frame < 300; frame++) {
            a.update(DT);
            b.update(DT);
            assertEquals(a.activeCount(), b.activeCount(), "第 " + frame + " 帧活跃数应一致");
            long ha = stateHash(a);
            long hb = stateHash(b);
            assertEquals(ha, hb, "第 " + frame + " 帧粒子状态应逐槽一致");
        }
    }

    @Test
    void allFiveTypesSpawn() {
        WaterfallParticles p = pool();
        for (int frame = 0; frame < 180; frame++) {
            p.update(DT);
        }
        assertTrue(p.countOfType(WaterfallParticles.TYPE_SPLASH) > 0, "应有落点水花");
        assertTrue(p.countOfType(WaterfallParticles.TYPE_MIST) > 0, "应有水雾");
        assertTrue(p.countOfType(WaterfallParticles.TYPE_STREAK) > 0, "应有丝状水束");
        assertTrue(p.countOfType(WaterfallParticles.TYPE_CREST) > 0, "应有海缘翻腾白沫");
        assertTrue(p.countOfType(WaterfallParticles.TYPE_SHEET) > 0, "应有水幕块（多层翻滚立体瀑布主体）");
    }

    @Test
    void sheetsTumbleAndFocusNearCamera() {
        WaterfallParticles p = pool();
        // 镜头正对北边、位于北边正上方偏外：水幕块应集中在镜头附近的那截北边幕面。
        p.setCamera(512.0f, -455.0f, 0.0f, -1.0f);
        for (int frame = 0; frame < 120; frame++) {
            p.update(DT);
        }
        int sheets = 0;
        boolean[] layers = new boolean[WaterfallParticles.SHEET_LAYERS];
        double a0 = 0.0;
        for (int i = 0; i < p.capacity(); i++) {
            if (p.activeAt(i) && p.typeAt(i) == WaterfallParticles.TYPE_SHEET) {
                sheets++;
                layers[p.layerAt(i)] = true;
                assertTrue(p.xAt(i) >= 512.0f - 141.0f && p.xAt(i) <= 1025.0f,
                        "水幕块应集中在镜头附近的 u 窗内，实际 x=" + p.xAt(i));
                a0 += p.angleAt(i);
            }
        }
        assertTrue(sheets > 0, "应生成水幕块");
        int seen = 0;
        for (boolean b : layers) {
            if (b) {
                seen++;
            }
        }
        assertTrue(seen >= 2, "至少两层水幕块同时在幕面上，实际层数=" + seen);
        p.update(DT);
        double a1 = 0.0;
        int sheets1 = 0;
        for (int i = 0; i < p.capacity(); i++) {
            if (p.activeAt(i) && p.typeAt(i) == WaterfallParticles.TYPE_SHEET) {
                sheets1++;
                a1 += p.angleAt(i);
            }
        }
        assertTrue(sheets1 > 0 && Math.abs(a1 - a0) > 1e-4, "水幕块应在翻滚（角度持续推进）");
    }

    @Test
    void alphaDecreasesWithDropAndMatchesCurtain() {
        WaterfallParticles p = pool();
        float top = p.topY();
        float landing = p.landingY();
        assertEquals(WaterfallCurtain.topY(SEA), top, 0.0f);
        float prev = Float.POSITIVE_INFINITY;
        for (float y = top; y >= landing; y -= 1.0f) {
            float a = p.curveAlphaForY(y);
            assertTrue(a <= prev + 1e-4f, "透明度随落差增大不应升高，y=" + y);
            prev = a;
        }
        // 曲线口径与 Item 425 水幕完全一致：幕顶最实、坠底最透。
        for (float y = top; y >= landing; y -= 2.0f) {
            float t = Math.max(0.0f, Math.min(1.0f, (top - y) / WaterfallCurtain.DROP_DEPTH));
            assertEquals(WaterfallCurtain.alphaAtDrop(t), p.curveAlphaForY(y), 1e-3f);
        }
        assertEquals(232.0f, p.curveAlphaForY(top), 0.5f, "幕顶应是 ALPHA_TOP");
        assertEquals(16.0f, p.curveAlphaForY(landing), 0.5f, "坠底应是 ALPHA_BOTTOM");
        // 渲染器层 alphaAt 再乘类型基础值与生命淡入淡出，仍不越界且非负。
        p.update(DT);
        for (int i = 0; i < p.capacity(); i++) {
            if (p.activeAt(i)) {
                float a = p.alphaAt(i);
                assertTrue(a >= 0.0f && a <= 1.0f, "粒子透明度应在 [0,1]，i=" + i + "：" + a);
            }
        }
    }

    @Test
    void particlesStayNearCurtain() {
        WaterfallParticles p = pool();
        float lo = SandboxParams.worldMinBlock(BOARD);
        float hi = SandboxParams.worldMaxBlock(BOARD);
        for (int frame = 0; frame < 1800; frame++) {
            p.update(DT);
            for (int i = 0; i < p.capacity(); i++) {
                if (!p.activeAt(i)) {
                    continue;
                }
                float x = p.xAt(i);
                float z = p.zAt(i);
                float y = p.yAt(i);
                assertTrue(x >= lo - 24.0f && x <= hi + 24.0f, "粒子应留在世界域边缘水幕附近，x=" + x);
                assertTrue(z >= lo - 24.0f && z <= hi + 24.0f, "粒子应留在世界域边缘水幕附近，z=" + z);
                assertTrue(y >= landingY() - 2.0f && y <= topY() + 16.0f, "粒子高度应在落点到幕顶附近，y=" + y);
            }
        }
    }

    private static float topY() {
        return WaterfallCurtain.topY(SEA);
    }

    private static float landingY() {
        return topY() - WaterfallCurtain.DROP_DEPTH;
    }

    /** 整池状态指纹：任何粒子被改写都会体现，用来判断两个池是否逐帧同序。 */
    private static long stateHash(WaterfallParticles p) {
        long h = 1469598103934665603L;
        for (int i = 0; i < p.capacity(); i++) {
            if (!p.activeAt(i)) {
                continue;
            }
            float[] xyz = {p.xAt(i), p.yAt(i), p.zAt(i)};
            for (float v : xyz) {
                h ^= Double.doubleToLongBits(v) & 0x7FFFFFFFFFFFFFFFL;
                h *= 1099511628211L;
            }
            h ^= p.typeAt(i);
            h ^= (long) p.stampAt(i);
            h *= 1099511628211L;
        }
        return h;
    }
}
