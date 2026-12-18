package com.yumo233.worldbox.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.audio.WaterfallAcoustics.Anchor;
import com.yumo233.worldbox.audio.WaterfallAcoustics.Reading;

/**
 * 瀑布环境音判据（Item 427）：锚点绑世界域边界 / 海平面、3D 距离衰减、
 * 音量与低通随距离单调变化、无瀑布时静音、日志读数格式可断言。
 */
class WaterfallAcousticsTest {
    private static final double EPS = 1.0e-9D;

    @Test
    void anchorsSitOnWorldDomainEdgesAtSeaLevel() {
        for (int size : new int[] {256, 512, 1024}) {
            SandboxParams params = new SandboxParams(size);
            List<Anchor> anchors = WaterfallAcoustics.anchors(params);
            assertEquals(4, anchors.size(), "size=" + size + " 应该正好 4 个边界锚点");
            int min = SandboxParams.worldMinBlock(size);
            int max = SandboxParams.worldMaxBlock(size);
            double mid = (min + max) / 2.0D;
            for (int i = 0; i < anchors.size(); i++) {
                Anchor a = anchors.get(i);
                assertEquals(params.seaLevel(), a.y(), EPS,
                        "size=" + size + " 锚点 " + i + " 的高度必须绑海平面 " + params.seaLevel());
                boolean onZEdge = a.x() == mid && (a.z() == min || a.z() == max);
                boolean onXEdge = a.z() == mid && (a.x() == min || a.x() == max);
                assertTrue(onZEdge || onXEdge,
                        "size=" + size + " 锚点 " + i + " 必须落在世界域 [" + min + "," + max + ") 边界边的中点，实际 " + a);
            }
            assertEquals(new Anchor(mid, params.seaLevel(), min), anchors.get(0), "锚点 0 是 z=min 边中点");
            assertEquals(new Anchor(mid, params.seaLevel(), max), anchors.get(1), "锚点 1 是 z=max 边中点");
            assertEquals(new Anchor(min, params.seaLevel(), mid), anchors.get(2), "锚点 2 是 x=min 边中点");
            assertEquals(new Anchor(max, params.seaLevel(), mid), anchors.get(3), "锚点 3 是 x=max 边中点");
        }
    }

    @Test
    void fullRangeIsFullVolumeAndOpenLowpass() {
        List<Anchor> anchors = WaterfallAcoustics.anchors(new SandboxParams(512));
        Anchor a = anchors.get(0);
        for (double d : new double[] {0.0D, 8.0D, 16.0D}) {
            Reading r = WaterfallAcoustics.evaluate(anchors, a.x(), a.y() + d, a.z());
            assertEquals(d, r.distance(), 1.0e-6D, "垂直抬高 " + d + " 格后距离应为 " + d);
            assertTrue(r.hasWaterfall(), "有锚点时 hasWaterfall 应为 true");
            assertTrue(r.audible(), "满音量半径内应出声");
            assertEquals("playing", r.reason(), "满音量半径内 reason=playing");
            assertEquals(1.0D, r.volume(), 1.0e-6D, "d=" + d + " 在 FULL_RANGE 内音量应为 1");
            assertEquals(WaterfallAcoustics.OPEN_CUTOFF_HZ, r.cutoffHz(), 1.0e-6D,
                    "d=" + d + " 在 FULL_RANGE 内低通应全开");
            assertEquals(0.0D, r.mix(), EPS, "d=" + d + " 不应混暗层");
            assertEquals(1.0D, r.brightVolume(), 1.0e-6D, "d=" + d + " 亮层音量应等于总音量");
            assertEquals(0.0D, r.darkVolume(), EPS, "d=" + d + " 暗层应为 0");
        }
        assertEquals(0, WaterfallAcoustics.evaluate(anchors, a.x(), a.y(), a.z()).anchorIndex(),
                "贴着锚点 0 时最近锚点应是 0");
    }

    @Test
    void halfwayPointMatchesClosedForm() {
        List<Anchor> anchors = WaterfallAcoustics.anchors(new SandboxParams(512));
        Anchor a = anchors.get(0);
        Reading r = WaterfallAcoustics.evaluate(anchors, a.x() + 72.0D, a.y(), a.z());
        assertEquals(72.0D, r.distance(), 1.0e-6D, "水平偏移 72 格，距离应为 72");
        assertEquals(Math.sqrt(2.0D) / 2.0D, r.volume(), 1.0e-6D, "d=72 半程音量 = cos(pi/4) = 0.7071");
        assertEquals(20000.0D * Math.sqrt(500.0D / 20000.0D), r.cutoffHz(), 1.0e-6D,
                "d=72 半程低通 = 20000*sqrt(0.025) = 3162.28 Hz");
        assertEquals(0.5D, r.mix(), 1.0e-9D, "d=72 混音比例应为 0.5");
        assertEquals(r.volume() * 0.5D, r.brightVolume(), 1.0e-9D, "亮层 = 音量*(1-mix)");
        assertEquals(r.volume() * 0.5D, r.darkVolume(), 1.0e-9D, "暗层 = 音量*mix");
        assertTrue(r.audible(), "半程仍应出声");
    }

    @Test
    void volumeAndLowpassFallMonotonicallyWithDistance() {
        List<Anchor> anchors = WaterfallAcoustics.anchors(new SandboxParams(512));
        Anchor a = anchors.get(0);
        double[] samples = {0.0D, 8.0D, 16.0D, 24.0D, 32.0D, 48.0D, 64.0D, 72.0D, 80.0D,
                96.0D, 112.0D, 120.0D, 127.0D, 128.0D, 160.0D};
        double prevVolume = Double.POSITIVE_INFINITY;
        double prevCutoff = Double.POSITIVE_INFINITY;
        double prevMix = -1.0D;
        double prevBright = Double.POSITIVE_INFINITY;
        double maxVolumeAt = -1.0D;
        System.out.println("[item427] 瀑布环境音距离采样（size=512，锚点 " + a + "）");
        for (double d : samples) {
            Reading r = WaterfallAcoustics.evaluate(anchors, a.x() + d, a.y(), a.z());
            assertEquals(d, r.distance(), 1.0e-6D, "采样距离应为 " + d);
            System.out.println("[item427] " + r.logLine());
            assertTrue(r.volume() >= 0.0D && r.volume() <= 1.0D, "d=" + d + " 音量必须落在 0..1");
            assertTrue(r.cutoffHz() >= WaterfallAcoustics.MUFFLED_CUTOFF_HZ
                    && r.cutoffHz() <= WaterfallAcoustics.OPEN_CUTOFF_HZ + 1.0e-6D,
                    "d=" + d + " 低通必须落在 500..20000 Hz，实际 " + r.cutoffHz());
            assertEquals(r.volume(), r.brightVolume() + r.darkVolume(), 1.0e-9D,
                    "d=" + d + " 亮层+暗层音量必须等于总音量");
            assertTrue(r.brightVolume() >= 0.0D && r.darkVolume() >= 0.0D, "d=" + d + " 两层音量不得为负");
            if (d > WaterfallAcoustics.FULL_RANGE && d < WaterfallAcoustics.MAX_RANGE) {
                assertTrue(r.volume() < prevVolume, "d=" + d + " 音量必须随距离严格下降");
                assertTrue(r.cutoffHz() < prevCutoff, "d=" + d + " 低通必须随距离严格下降（更闷）");
                assertTrue(r.mix() > prevMix, "d=" + d + " 暗层比例必须随距离严格上升");
                assertTrue(r.brightVolume() < prevBright, "d=" + d + " 亮层音量必须随距离严格下降");
                assertTrue(r.audible(), "d=" + d + " 在可听半径内应出声");
            }
            if (d >= WaterfallAcoustics.MAX_RANGE) {
                assertEquals(0.0D, r.volume(), 0.0D, "d=" + d + " 超出可听半径必须静音");
                assertEquals(0.0D, r.brightVolume(), 0.0D, "d=" + d + " 静音时亮层必须为 0");
                assertEquals(0.0D, r.darkVolume(), 0.0D, "d=" + d + " 静音时暗层必须为 0");
                assertFalse(r.audible(), "d=" + d + " 超出可听半径 audible 必须为 false");
                assertEquals("out-of-range", r.reason(), "d=" + d + " reason 应为 out-of-range");
                assertTrue(r.hasWaterfall(), "d=" + d + " 瀑布仍绑定在边界上，只是听不到");
                assertEquals(WaterfallAcoustics.MUFFLED_CUTOFF_HZ, r.cutoffHz(), 1.0e-9D,
                        "d=" + d + " 静音时低通停在下限 500 Hz");
                assertEquals(1.0D, r.mix(), 1.0e-9D, "d=" + d + " 静音时 mix=1（全暗层）");
            }
            prevVolume = r.volume();
            prevCutoff = r.cutoffHz();
            prevMix = r.mix();
            prevBright = r.brightVolume();
            maxVolumeAt = Math.max(maxVolumeAt, r.volume());
        }
        assertEquals(1.0D, maxVolumeAt, 1.0e-9D, "整条曲线上最大音量应为 1.0");
    }

    @Test
    void distanceIsThreeDimensionalNotHorizontalOnly() {
        List<Anchor> anchors = WaterfallAcoustics.anchors(new SandboxParams(512));
        Anchor a = anchors.get(0);
        Reading ground = WaterfallAcoustics.evaluate(anchors, a.x(), a.y(), a.z());
        Reading lifted = WaterfallAcoustics.evaluate(anchors, a.x(), a.y() + 100.0D, a.z());
        assertEquals(100.0D, lifted.distance(), 1.0e-6D, "水平贴着锚点、只抬高 100 格，3D 距离应为 100");
        assertEquals(Math.cos(0.75D * Math.PI / 2.0D), lifted.volume(), 1.0e-6D,
                "d=100 → t=0.75，音量应为 cos(3pi/8)=0.38268");
        assertTrue(lifted.volume() < ground.volume(), "抬高后音量必须比地面小");
        assertTrue(Math.abs(ground.volume() - lifted.volume()) > 1.0e-3D,
                "如果只算水平距离，抬高 100 格音量仍会是 1.0，那就不算 3D 空间化");
        Reading horizontal = WaterfallAcoustics.evaluate(anchors, a.x() + 50.0D, a.y(), a.z());
        assertEquals(50.0D, horizontal.distance(), 1.0e-6D, "纯水平偏移 50 格距离应为 50");
    }

    @Test
    void nearestAnchorWins() {
        SandboxParams params = new SandboxParams(512);
        List<Anchor> anchors = WaterfallAcoustics.anchors(params);
        Anchor third = anchors.get(2);
        Reading r = WaterfallAcoustics.evaluate(anchors, third.x() + 4.0D, third.y(), third.z());
        assertEquals(2, r.anchorIndex(), "贴着锚点 2 应选锚点 2");
        assertEquals(4.0D, r.distance(), 1.0e-6D, "到锚点 2 的距离应为 4");
        assertEquals(1.0D, r.volume(), 1.0e-6D, "距离 4 在满音量半径内");
    }

    @Test
    void emptyAnchorsAreSilent() {
        for (Reading r : new Reading[] {
                WaterfallAcoustics.evaluate(List.of(), 0.0D, 66.0D, 0.0D),
                WaterfallAcoustics.evaluate(null, 0.0D, 66.0D, 0.0D),
                WaterfallAcoustics.silent()}) {
            assertFalse(r.hasWaterfall(), "没有瀑布时 hasWaterfall 必须为 false");
            assertFalse(r.audible(), "没有瀑布必须静音");
            assertEquals("no-waterfall", r.reason(), "没有瀑布 reason=no-waterfall");
            assertEquals(-1, r.anchorIndex(), "没有瀑布 anchor=-1");
            assertEquals(0.0D, r.volume(), 0.0D, "没有瀑布音量必须为 0");
            assertEquals(0.0D, r.brightVolume(), 0.0D, "没有瀑布亮层音量必须为 0");
            assertEquals(0.0D, r.darkVolume(), 0.0D, "没有瀑布暗层音量必须为 0");
            String line = r.logLine();
            assertTrue(line.startsWith("[worldbox] audio waterfall active=false reason=no-waterfall"),
                    "静音读数日志前缀/字段不对：" + line);
            assertTrue(line.contains(" vol=0.000 cutoff=0.0 mix=1.000 bright=0.000 dark=0.000"),
                    "静音读数日志尾部字段不对：" + line);
            System.out.println("[item427] silent " + line);
        }
        Reading notSandbox = WaterfallAcoustics.silent("not-sandbox");
        assertFalse(notSandbox.audible(), "非沙盘世界必须静音");
        assertEquals(0.0D, notSandbox.volume(), 0.0D, "非沙盘世界音量必须为 0");
        assertTrue(notSandbox.logLine().contains("active=false reason=not-sandbox"),
                "非沙盘读数应带 not-sandbox：" + notSandbox.logLine());
    }

    @Test
    void logLineFormatIsFrozenForGateScripts() {
        List<Anchor> anchors = WaterfallAcoustics.anchors(new SandboxParams(512));
        Anchor a = anchors.get(0);
        Reading r = WaterfallAcoustics.evaluate(anchors, a.x() + 72.0D, a.y(), a.z());
        assertEquals(
                "[worldbox] audio waterfall active=true reason=playing anchor=0 dist=72.00 vol=0.707 cutoff=3162.3 mix=0.500 bright=0.354 dark=0.354",
                r.logLine(),
                "读数行格式被改了会破坏门禁脚本，必须保持固定字段与小数位");
        assertEquals(
                "[worldbox] audio waterfall active=false reason=no-waterfall anchor=-1 dist=-1.00 vol=0.000 cutoff=0.0 mix=1.000 bright=0.000 dark=0.000",
                WaterfallAcoustics.silent().logLine(),
                "静音读数行格式同样冻结");
    }

    @Test
    void bothSandboxSizesHaveReachableAnchors() {
        for (int size : new int[] {512, 1024}) {
            SandboxParams params = new SandboxParams(size);
            List<Anchor> anchors = WaterfallAcoustics.anchors(params);
            int min = SandboxParams.worldMinBlock(size);
            int max = SandboxParams.worldMaxBlock(size);
            double mid = (min + max) / 2.0D;
            double y = params.seaLevel();
            // 四条边的中点往世界内侧 2 格，全部在满音量半径内
            List<Anchor> probes = List.of(
                    new Anchor(mid, y, min + 2.0D),
                    new Anchor(mid, y, max - 2.0D),
                    new Anchor(min + 2.0D, y, mid),
                    new Anchor(max - 2.0D, y, mid));
            for (Anchor p : probes) {
                Reading r = WaterfallAcoustics.evaluate(anchors, p.x(), p.y(), p.z());
                assertEquals(2.0D, r.distance(), 1.0e-6D, "size=" + size + " 锚点内侧 2 格距离应为 2");
                assertTrue(r.hasWaterfall(), "size=" + size + " 四边应有瀑布绑定");
                assertTrue(r.audible(), "size=" + size + " 距边界 2 格应能听到瀑布，实际 " + r.logLine());
                assertEquals(1.0D, r.volume(), 1.0e-6D, "size=" + size + " 紧贴边界应满音量");
            }
            // 世界正中心离四条边都一样远（> MAX_RANGE），必须静音
            Reading center = WaterfallAcoustics.evaluate(anchors, params.centerX(), y, params.centerZ());
            assertFalse(center.audible(), "size=" + size + " 世界正中心离边界超过 128 格应静音");
            assertEquals("out-of-range", center.reason(), "size=" + size + " 中心 reason=out-of-range");
        }
    }
}
