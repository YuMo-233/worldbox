package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.IntBinaryOperator;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 体素远景的纯数据门禁（G26–G30、G33）。全部不碰 Minecraft：直接造高度图再建网格。
 */
class VoxelFarTest {

    private static final int SEA = 66;

    @Test
    void cancelledMeshLeavesNextBuildUsable() {
        SandboxHeightmap map = rolling(128);
        Thread.currentThread().interrupt();
        try {
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CancellationException.class,
                    () -> VoxelTerrainMap.build(map, 1, 64, 64));
        } finally {
            Thread.interrupted();
        }
        assertTrue(VoxelTerrainMap.build(map).quadCount() > 0);
    }

    // ------------------------------------------------------------------ G26

    /** 每格一张平顶；侧壁只出现在邻居更矮的那面，比例落在 [0.2,0.8]；没有任何一格画到 6 个面。 */
    @Test
    void flatTopsAndWalls() {
        SandboxHeightmap map = rolling(256);
        FarTerrainMap terrain = FarTerrainMap.build(map);

        assertEquals(terrain.cellCount(), terrain.topQuads(), "平顶数必须等于采样格总数");
        double ratio = terrain.wallQuads() / (double) terrain.topQuads();
        assertTrue(ratio >= 0.2 && ratio <= 0.8,
                "侧壁/平顶 = " + ratio + "，应落在 [0.2, 0.8]");

        // 每一格最多 1 张顶面 + 4 面侧壁（+1 张水面），绝不会有 6 个面。
        int terrainQuads = 0;
        for (int i = 0; i < terrain.regionCount(); i++) {
            terrainQuads += terrain.region(i).quadCount();
        }
        int expected = terrain.topQuads() + terrain.wallQuads() + terrain.waterQuads();
        assertEquals(expected, terrainQuads, "区域里除了顶面/侧壁/水面/树，不该有别的四边形");
        assertTrue(terrain.waterQuads() > 0, "这张图有低于海平面的格子，应该生成水面");

        boolean[] walls = VoxelTerrainMap.walls(70, 69, 69, 69, 69);
        assertEquals(4, walls.length);
        for (boolean wall : walls) {
            assertTrue(wall, "四邻都矮一格，四个面都该画");
        }
        boolean[] none = VoxelTerrainMap.walls(70, 70, 71, 72, 70);
        assertFalse(none[0] || none[2] || none[3], "邻居不低于自己就不画");
    }

    // ------------------------------------------------------------------ G27

    /** 平地中间 0 面、四面都矮 4 面、只比 +X 矮 1 面且法线朝 +X。 */
    @Test
    void visibleWallsOnly() {
        int[][] heights = new int[7][7];
        for (int z = 0; z < 7; z++) {
            java.util.Arrays.fill(heights[z], 70);
        }
        // (5,1) 比四邻都高 4 格。
        heights[1][5] = 74;
        // (2,2) 只比 +X 邻 (3,2) 高；-X(1,2)、+Z(2,3)、-Z(2,1) 都比它高。
        heights[2][2] = 78;
        heights[2][1] = 90;
        heights[3][2] = 90;
        heights[1][2] = 90;
        VoxelSurface surface = VoxelSurface.create(board(heights), 1, 3, 3);

        // (5,5)：邻居都跟它一样高 → 一个侧壁都不画。
        assertWallCount(surface, 5, 5, 0);

        // (5,1) 高出四邻 4 格 → 四面全画。
        assertWallCount(surface, 5, 1, 4);

        // (2,2) 比 +X(3,2) 高、但 −X(1,2)/+Z(2,3)/−Z(2,1) 都比它高 → 只有 +X 那一面。
        boolean[] walls = VoxelTerrainMap.wallsAt(surface, 2, 2, 1, 1, true);
        assertArrayEquals(new boolean[]{true, false, false, false}, walls, "只有 +X 邻更矮");

        float[] face = VoxelTerrainMap.wallFace(VoxelTerrainMap.SIDE_X_POS, 2, 2, 3, 3, 78, 70);
        float[] normal = cross(face, 0);
        assertTrue(normal[0] > 0.9f && Math.abs(normal[1]) < 1e-3f && Math.abs(normal[2]) < 1e-3f,
                "这一面的外法线应朝 +X，实际 " + normal[0] + "," + normal[1] + "," + normal[2]);
        assertEquals(1.0f, normal[0], 0.001f);
    }

    // ------------------------------------------------------------------ G28

    /** 每个顶点色都必须是「6 基色之一 × f」，f∈[0.62,1.61]，方向偏角 < 0.02。 */
    @Test
    void vertexColorsStayOnPaletteRays() {
        SandboxHeightmap map = rolling(512);
        FarTerrainMap terrain = FarTerrainMap.build(map);

        int checked = 0;
        for (int i = 0; i < terrain.regionCount(); i++) {
            checked += checkColors(terrain.region(i));
        }
        checked += checkColors(terrain.solid());
        assertTrue(checked > 100_000, "颜色检查的顶点太少：" + checked);

        // 海面是纯水色、平齐一层，单独算（G36）。
        float oceanY = OceanPlane.height(terrain.seaLevel());
        for (int i = 0; i < terrain.ocean().vertexCount(); i++) {
            assertEquals(VoxelBaseColors.WATER, terrain.ocean().colors[i], "海面顶点颜色不是原版水色");
            assertEquals(oceanY, terrain.ocean().positions[i * 3 + 1], 1.0e-4f, "海面顶点高度不是 seaLevel - 0.5");
        }
    }

    // ------------------------------------------------------------------ G29

    /**
     * LOD 只有一个来源：视角状态机给的格宽（近景 V=1、俯瞰 V=4）。
     * 这里只验「格宽 → 细层跨度」和滞回本身；状态判定见 {@code ViewStateTest}。
     */
    @Test
    void levelOfDetail() {
        // 细层覆盖：V=4 铺满整盘，V=1 是 512 格窗口（盘小于 512 就整盘）。
        assertEquals(1024, VoxelLod.fineSpan(VoxelLod.OVERVIEW_LOD, 1024));
        assertEquals(512, VoxelLod.fineSpan(VoxelLod.OVERVIEW_LOD, 512));
        assertEquals(512, VoxelLod.fineSpan(VoxelLod.MIN_LOD, 1024));
        assertEquals(256, VoxelLod.fineSpan(VoxelLod.MIN_LOD, 256), "盘比窗口小就整盘");
        // 近景窗口原点按 128 格步长对齐（spec §2.5）
        assertEquals(128, VoxelLod.WINDOW_ALIGN);

        // 滞回：只差一帧不切换，连续 10 帧才切。
        VoxelLod.Hysteresis hysteresis = new VoxelLod.Hysteresis();
        hysteresis.reset(VoxelLod.MIN_LOD);
        assertFalse(hysteresis.update(VoxelLod.OVERVIEW_LOD), "单帧不同不该切");
        assertEquals(VoxelLod.MIN_LOD, hysteresis.current());
        for (int frame = 0; frame < VoxelLod.HYSTERESIS_FRAMES - 2; frame++) {
            assertFalse(hysteresis.update(VoxelLod.OVERVIEW_LOD), "第 " + (frame + 2) + " 帧还不该切");
        }
        assertTrue(hysteresis.update(VoxelLod.OVERVIEW_LOD), "连续 10 帧同值之后应该切");
        assertEquals(VoxelLod.OVERVIEW_LOD, hysteresis.current());
        assertFalse(hysteresis.update(VoxelLod.OVERVIEW_LOD), "已经切过去了，再问就不算变化");
    }

    // ------------------------------------------------------------------ 指令报告

    /** `/worldbox far lod|info` 的两句话必须能格式化出来（格式化符与实参类型对得上，不会抛异常）。 */
    @Test
    void debugReportsFormat() {
        String empty = FarDebugStats.lodReport();
        assertTrue(empty.contains("还没有网格"), "没建网格时也要有一句人话：" + empty);

        FarDebugStats.lod = 4;
        FarDebugStats.targetLod = 4;
        FarDebugStats.cameraY = 561.6f;
        FarDebugStats.fineSpan = 1024;
        FarDebugStats.fineX0 = 0;
        FarDebugStats.fineZ0 = 0;
        FarDebugStats.rebuildCount = 3;
        FarDebugStats.farPlane = 2150.4f;
        FarDebugStats.quadCount = 138861;
        FarDebugStats.topQuads = 65536;
        FarDebugStats.wallQuads = 62439;
        FarDebugStats.waterQuads = 5703;
        FarDebugStats.vertexCount = 755444;
        FarDebugStats.cells = 65536;
        FarDebugStats.buildMillis = 105L;
        FarDebugStats.drawMicros = 4200L;
        FarDebugStats.bytes = 15L * 1048576L;
        FarDebugStats.fogStartDuringDraw = VoxelFarPlane.FOG_OFF;

        String lod = FarDebugStats.lodReport();
        assertTrue(lod.contains("V=4") && lod.contains("状态"), "LOD 报告内容不对：" + lod);
        String info = FarDebugStats.infoReport();
        assertTrue(info.contains("2150") && info.contains("138861"), "资源报告内容不对：" + info);
        assertTrue(info.contains("10000000"), "雾起要打出来（G32）：" + info);
        FarDebugStats.lod = -1;
    }

    // ------------------------------------------------------------------ G31

    /**
     * 远裁剪面（§2.1）：原版视距 4 只有 256 格、视距 12 只有 768 格，远景必须自己撑到 2048+。
     * 顺带验 fovY 反解：m11 = 1/tan(fovY/2)。
     */
    @Test
    void farPlaneClearsTheWholeBoard() {
        for (int size : new int[]{128, 512, 1024, 2048}) {
            float far = VoxelFarPlane.farPlane(size);
            // 棋盘对角线的两倍都装得下，从盘内任意一点看到最远角都不会被裁。
            double diagonal = size * Math.sqrt(2.0);
            assertTrue(far >= 2048.0f, "沙盘 " + size + " 的远裁剪面 " + far + " 小于 2048");
            assertTrue(far > diagonal, "沙盘 " + size + " 的远裁剪面 " + far + " 装不下对角线 " + diagonal);
        }
        // 视距与远裁剪面无关：视距 4（原版 256 格）也要画到 2048 格以外。
        assertTrue(VoxelFarPlane.farPlane(1024) >= 2048.0f);
        assertEquals(2048.0f, VoxelFarPlane.farPlane(128), 1.0e-3f);
        assertEquals(1.0E7f, VoxelFarPlane.FOG_OFF, 1.0e-3f);

        // m11 = 1/tan(fovY/2)：70° 竖直视场反解回来还是 70°。
        float fov = (float) Math.toRadians(70.0);
        float m11 = (float) (1.0 / Math.tan(fov * 0.5));
        assertEquals(70.0f, (float) Math.toDegrees(VoxelFarPlane.fovYFromM11(m11)), 0.01f);
        assertEquals(70.0f, (float) Math.toDegrees(VoxelFarPlane.fovYFromM11(0.0f)), 0.01f);
    }

    @Test
    void meshKeepsTheSamplingSurfaceUsedForItsOwnLod() {
        SandboxHeightmap map = board(64, (x, z) -> SEA + x + z);
        for (int lod : new int[]{1, 4}) {
            FarTerrainMap mesh = FarTerrainMap.build(map, lod, 18.5, 32.5);
            VoxelSurface surface = mesh.surface();
            assertTrue(surface == mesh.surface(), "贴地查询不应重新创建采样面");
            assertEquals(mesh.lod(), surface.lod());
            assertEquals(mesh.fineX0(), surface.fineX0());
            assertEquals(mesh.fineZ0(), surface.fineZ0());
            assertEquals(mesh.fineSpan(), surface.fineSpan());
            assertEquals(surface.fineHeight(7 / lod * lod, 11 / lod * lod), surface.renderedTopY(7, 11));
        }
    }

    // ------------------------------------------------------------------ G30

    /** 细层外的粗层不比自己覆盖的细格矮；细层区内粗层一张四边形都不出。 */
    @Test
    void coarseLayerCoversFineSeam() {
        // 盘要大于近景窗口（512），细层外面才有粗层可查
        SandboxHeightmap map = rolling(1024);
        VoxelSurface surface = VoxelSurface.create(map, 1, 120, 120);
        assertEquals(512, surface.fineSpan(), "V=1 的细层窗口应覆盖 512 格");

        int coarse = VoxelSurface.COARSE;
        int checked = 0;
        for (int cz = 0; cz < surface.size() / coarse; cz++) {
            for (int cx = 0; cx < surface.size() / coarse; cx++) {
                int x = cx * coarse;
                int z = cz * coarse;
                if (surface.inFine(x, z) && surface.inFine(x + coarse - 1, z + coarse - 1)) {
                    continue;
                }
                int top = surface.coarseHeight(x, z);
                for (int dz = 0; dz < coarse; dz++) {
                    for (int dx = 0; dx < coarse; dx++) {
                        int px = x + dx;
                        int pz = z + dz;
                        if (px >= surface.size() || pz >= surface.size()) {
                            continue;
                        }
                        int fine = surface.fineHeight(px, pz);
                        assertTrue(top >= fine,
                                "粗格 (" + x + "," + z + ") 高 " + top + "，比它盖住的细格 ("
                                        + px + "," + pz + ") 高 " + fine + " 还矮");
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 10_000, "检查的细格太少：" + checked);

        // 细层区内粗层不生成四边形：总格数 = 细层格数 + 细层外的粗格数。
        VoxelTerrainMap.Built built = VoxelTerrainMap.build(map, 1, 120, 120);
        int fineCells = (surface.fineSpan() / 1) * (surface.fineSpan() / 1);
        int coarseCells = (surface.size() / coarse) * (surface.size() / coarse);
        int coveredCoarseCells = 0;
        for (int cz = 0; cz < surface.size() / coarse; cz++) {
            for (int cx = 0; cx < surface.size() / coarse; cx++) {
                int x = cx * coarse;
                int z = cz * coarse;
                if (x >= surface.fineX0() && x + coarse <= surface.fineX1()
                        && z >= surface.fineZ0() && z + coarse <= surface.fineZ1()) {
                    coveredCoarseCells++;
                }
            }
        }
        assertEquals(fineCells + coarseCells - coveredCoarseCells, built.cellCount(),
                "细层区内不该再有粗层四边形");
        assertEquals(built.lod(), 1);
        assertTrue(built.lowestY() > 0);
    }

    // ------------------------------------------------------------------ G33

    /** 同一张高度图连建两次，顶点缓冲逐字节相同。 */
    @Test
    void deterministicBuild() {
        SandboxHeightmap map = rolling(256);
        FarTerrainMap a = FarTerrainMap.build(map);
        FarTerrainMap b = FarTerrainMap.build(map);

        assertEquals(a.regionCount(), b.regionCount());
        for (int i = 0; i < a.regionCount(); i++) {
            assertArrayEquals(a.region(i).positions, b.region(i).positions, "区域 " + i + " 的位置不一样");
            assertArrayEquals(a.region(i).colors, b.region(i).colors, "区域 " + i + " 的颜色不一样");
            assertArrayEquals(a.region(i).quadVerts, b.region(i).quadVerts, "区域 " + i + " 的顶点索引不一样");
        }
        assertArrayEquals(a.solid().positions, b.solid().positions);
        assertArrayEquals(a.solid().colors, b.solid().colors);
        assertArrayEquals(a.ocean().positions, b.ocean().positions);
        assertArrayEquals(a.ocean().colors, b.ocean().colors);
        assertArrayEquals(a.ocean().cellHashes, b.ocean().cellHashes);
        assertEquals(a.quadCount(), b.quadCount());
        assertEquals(a.vertexCount(), b.vertexCount());
    }

    // ------------------------------------------------------------------ G36 / G37：盘外是海

    /** 海面比 seaLevel 低半格；盘内湖面低 0.125 格，两者不同高也不同几何。 */
    @Test
    void oceanIsHalfBlockBelowSeaLevel() {
        assertEquals(SEA - 0.5f, OceanPlane.height(SEA), 1.0e-6f, "海面该在 seaLevel - 0.5");
        assertEquals(0.5f, OceanPlane.DROP, 1.0e-6f);
        FarGeometry ocean = OceanPlane.build(SEA, 1024);
        assertEquals(4, ocean.quadCount(), "回字形海面是四条边、四个四边形");
        assertEquals(16, ocean.vertexCount());
        for (int i = 0; i < ocean.vertexCount(); i++) {
            assertEquals(SEA - 0.5f, ocean.positions[i * 3 + 1], 1.0e-6f, "海面顶点高度不对");
            assertEquals(VoxelBaseColors.WATER, ocean.colors[i], "海面颜色该是原版水色");
            assertTrue(ocean.cellHashes[i] < 0.0f, "海面不该被接缝啃掉");
        }
        // 环的外沿正好是世界域：边长 = 2 × 棋盘（1024 → 2048），不再铺到 ±4096
        float oceanMinX = Float.MAX_VALUE;
        float oceanMaxX = -Float.MAX_VALUE;
        for (int i = 0; i < ocean.vertexCount(); i++) {
            oceanMinX = Math.min(oceanMinX, ocean.positions[i * 3]);
            oceanMaxX = Math.max(oceanMaxX, ocean.positions[i * 3]);
        }
        assertEquals(-512.0f, oceanMinX, 1.0e-6f, "世界域下界该是 center - size = -512");
        assertEquals(1536.0f, oceanMaxX, 1.0e-6f, "世界域上界该是 center + size = 1536");
        assertEquals(2048.0f, oceanMaxX - oceanMinX, 1.0e-6f, "海洋边长该是棋盘边长的 2 倍");
        // 棋盘内湖面还是低 0.125，和海面差 0.375 格，不会闪
        assertEquals(0.125f, VoxelTerrainMap.WATER_DROP, 1.0e-6f);
        assertTrue(Math.abs(OceanPlane.DROP - VoxelTerrainMap.WATER_DROP) > 0.05f, "海面和湖面不能同高");
        assertEquals(VoxelTerrainMap.WATER_COLOR, VoxelBaseColors.WATER, "湖面和海面必须同一个颜色");
    }

    // ------------------------------------------------------------------ G38 / G39：接缝毛边

    /** 过渡进度：带内从 0 涨到 1，带外夹住；过渡带起点终点照视距算。 */
    @Test
    void seamProgressRampsOverTheFadeBand() {
        float radius = SeamMask.radiusInBlocks(8);
        assertEquals(128.0f, radius, 1.0e-6f, "视距 8 区块 = 128 格");
        assertEquals(76.8f, SeamMask.fadeStart(radius), 1.0e-4f);
        assertEquals(128.0f, SeamMask.fadeEnd(radius), 1.0e-4f);
        assertEquals(0.0f, SeamMask.progress(0.0, radius), 1.0e-6f);
        assertEquals(0.0f, SeamMask.progress(SeamMask.fadeStart(radius), radius), 1.0e-6f);
        assertEquals(0.5f, SeamMask.progress((SeamMask.fadeStart(radius) + SeamMask.fadeEnd(radius)) * 0.5, radius), 1.0e-5f);
        assertEquals(1.0f, SeamMask.progress(SeamMask.fadeEnd(radius), radius), 1.0e-6f);
        assertEquals(1.0f, SeamMask.progress(9999.0, radius), 1.0e-6f, "带外夹在 1");
        // 视距越小过渡带越近，但永远不会退化成 0 宽
        assertEquals(32.0f, SeamMask.radiusInBlocks(2), 1.0e-6f);
        assertEquals(32.0f, SeamMask.radiusInBlocks(0), 1.0e-6f, "视距最小按 2 算");
        assertTrue(SeamMask.fadeEnd(32.0f) > SeamMask.fadeStart(32.0f));
    }

    /**
     * Item 104 / G169 / G172 的地形前提：近景机位到前线城只有 55 格，视距 12 区块（192 格）时
     * 过渡带起点 115.2 格，这一整片远景格都被接缝掩码啃掉 ⇒ art RT 在相机周围 alpha 恒 0。
     * 近景血迹因此不能画在 art RT 里（会被 sandbox_post 的 art.a&lt;0.5 discard 连同领土一起丢掉）。
     */
    @Test
    void nearCameraRegionIsCulledAtGateRenderDistance() {
        float radius = SeamMask.radiusInBlocks(12);
        assertEquals(192.0f, radius, 1.0e-6f, "视距 12 区块 = 192 格（门禁客户端 options.txt 的 renderDistance）");
        assertEquals(115.2f, SeamMask.fadeStart(radius), 1.0e-4f);
        assertEquals(0.0f, SeamMask.progress(55.0, radius), 1.0e-6f, "55 格在过渡带起点以内");
        assertEquals(1.0f, SeamMask.eaten(55.0, radius), 1.0e-6f, "带内 eaten=1 ⇒ 整格让给真方块");
        for (int x = 120; x <= 128; x++) {
            for (int z = 20; z <= 28; z++) {
                assertTrue(SeamMask.culled(x, z, 55.0, radius),
                        "相机附近 115 格内的远景格必须全被啃掉，否则 art RT 不是空的");
            }
        }
    }

    /** 每格伪随机值是固定的（同格永远同值），且分布铺得开；带外一格都不啃，带内是麻点。 */
    @Test
    void seamMaskIsStableAndPatchy() {
        float radius = SeamMask.radiusInBlocks(8);
        for (int x = 0; x < 64; x++) {
            for (int z = 0; z < 64; z++) {
                float h = SeamMask.cellHash(x, z);
                assertEquals(h, SeamMask.cellHash(x, z), "同一格两次算出不同的值，镜头一动就会闪");
                assertTrue(h >= 0.0f && h < 1.0f, "伪随机值该在 [0,1)：" + h);
                // 相机脚下：远景整格让给真方块（那一圈区块必然已加载），啃除率 1 恒大于 hash
                assertTrue(SeamMask.culled(x, z, 0.0, radius), "相机脚下该整格让给真方块");
                assertTrue(SeamMask.culled(x, z, SeamMask.fadeStart(radius) - 1.0, radius), "过渡带以内该全啃");
                // 视距线及以外：远景体素顶上，一个不啃（不然漏出天空）
                assertFalse(SeamMask.culled(x, z, SeamMask.fadeEnd(radius) + 1.0, radius), "视距线外不该有洞");
            }
        }
        // 带正中（p=0.5）大约一半被啃：既不是全留也不是全啃
        double mid = (SeamMask.fadeStart(radius) + SeamMask.fadeEnd(radius)) * 0.5;
        int culled = 0;
        int total = 0;
        for (int x = 0; x < 128; x++) {
            for (int z = 0; z < 128; z++) {
                total++;
                if (SeamMask.culled(x, z, mid, radius)) {
                    culled++;
                }
            }
        }
        double share = (double) culled / (double) total;
        assertTrue(share > 0.35 && share < 0.65, "过渡带正中的啃除比例 " + share + " 不在 0.35~0.65，麻点不够随机");
        // 每个格子四个顶点共用同一个 hash（建网格时写死），所以一格只会整片消失，不会留半个四边形
        assertTrue(SeamMask.NEVER_CULL < 0.0f, "哨兵值必须为负，着色器靠它认海面");
        assertTrue(SeamMask.SINK_DEPTH > 0.0f && SeamMask.SINK_DEPTH < 0.5f, "下压量该是零点几格");
    }

    /**
     * G38：镜头来回移动时，同一格在同一距离档上「啃不啃」的结论必须恒定。
     *
     * <p>来回走同一条路，第二趟不该出现任何翻转——一旦翻转，玩家看到的就是远景格在自己脚边闪。
     */
    @Test
    void seamVerdictDoesNotFlipWhenCameraRoams() {
        float radius = SeamMask.radiusInBlocks(8);
        SeamStability probe = new SeamStability();
        // 走一个来回：先在过渡带里横向平移，再原路走回来
        for (int i = 0; i <= 40; i++) {
            probe.sample(512.0 + i * 3.0, 512.0, radius, 8, 1024);
        }
        for (int i = 40; i >= 0; i--) {
            probe.sample(512.0 + i * 3.0, 512.0, radius, 8, 1024);
        }
        assertEquals(0, probe.flips(), "镜头来回走，同一格在同一距离档上翻了脸");
        assertTrue(probe.samples() > 0, "探针一个样本都没采到");
    }

    // ------------------------------------------------------------------ 工具

    private static int checkColors(FarGeometry geometry) {
        for (int color : geometry.colors) {
            double len = length(color);
            assertTrue(len > 1.0, "顶点色不能是纯黑：" + Integer.toHexString(color));
            int nearest = -1;
            double best = -2.0;
            for (int i = 0; i < TerrainPalette.COUNT; i++) {
                int base = VoxelBaseColors.color(i);
                double cos = dot(color, base) / (len * length(base));
                if (cos > best) {
                    best = cos;
                    nearest = base;
                }
            }
            // 水面颜色是工单 §3.5 指定的，不在 6 基色里，也当一条合法射线。
            double waterCos = dot(color, VoxelTerrainMap.WATER_COLOR)
                    / (len * length(VoxelTerrainMap.WATER_COLOR));
            double cos = Math.max(best, waterCos);
            double baseLen = best >= waterCos ? length(nearest) : length(VoxelTerrainMap.WATER_COLOR);
            double f = len / baseLen;
            assertTrue(f >= VoxelStyle.SHADE_MIN - 1e-3 && f <= VoxelStyle.SHADE_MAX + 1e-3,
                    "f=" + f + " 超出 [0.62, 1.61]");
            assertTrue(cos > 0.98, "颜色方向跑偏了，cos=" + cos + "（颜色 " + Integer.toHexString(color) + "）");
        }
        return geometry.colors.length;
    }

    private static double length(int packed) {
        double r = packed & 0xFF;
        double g = (packed >> 8) & 0xFF;
        double b = (packed >> 16) & 0xFF;
        return Math.sqrt(r * r + g * g + b * b);
    }

    private static double dot(int a, int b) {
        return (a & 0xFF) * (double) (b & 0xFF)
                + ((a >> 8) & 0xFF) * (double) ((b >> 8) & 0xFF)
                + ((a >> 16) & 0xFF) * (double) ((b >> 16) & 0xFF);
    }

    private static void assertWallCount(VoxelSurface surface, int x, int z, int expected) {
        boolean[] walls = VoxelTerrainMap.wallsAt(surface, x, z, 1, 1, true);
        int count = 0;
        for (boolean wall : walls) {
            if (wall) {
                count++;
            }
        }
        assertEquals(expected, count, "(" + x + "," + z + ") 的侧壁数不对");
    }

    /** 四边形前三个顶点算外法线（与 FarTerrainRasterizer 的绕序一致）。 */
    private static float[] cross(float[] face, int vertex) {
        int base = vertex * 3;
        float ax = face[base + 3] - face[base];
        float ay = face[base + 4] - face[base + 1];
        float az = face[base + 5] - face[base + 2];
        float bx = face[base + 6] - face[base];
        float by = face[base + 7] - face[base + 1];
        float bz = face[base + 8] - face[base + 2];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        return new float[]{nx / len, ny / len, nz / len};
    }

    /** 起伏地形：坡够多但不过分碎，侧壁比例稳稳落在工单要求的区间里。 */
    private static SandboxHeightmap rolling(int size) {
        return board(size, (x, z) -> {
            double h = SEA + 6.0 * (valueNoise(x / 70.0, z / 70.0) - 0.5) * 2.0
                    + 2.0 * (valueNoise(x / 23.0, z / 23.0) - 0.5) * 2.0;
            return (int) Math.round(h);
        });
    }

    /** 全森林色的平地。 */
    private static SandboxHeightmap forest(int size) {
        return board(size, (x, z) -> SEA + 10, TerrainPalette.FOREST);
    }

    private static SandboxHeightmap board(int[][] heights) {
        int size = heights.length;
        short[] top = new short[size * size];
        byte[] colors = new byte[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                top[z * size + x] = (short) (heights[z][x] - 1);
                colors[z * size + x] = (byte) TerrainPalette.colorIndex(heights[z][x], SEA, 0.9);
            }
        }
        return new SandboxHeightmap(size, SEA, top, colors);
    }

    private static SandboxHeightmap board(int size, IntBinaryOperator height) {
        return board(size, height, Integer.MIN_VALUE);
    }

    private static SandboxHeightmap board(int size, IntBinaryOperator height, int flatColor) {
        short[] top = new short[size * size];
        byte[] colors = new byte[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int h = height.applyAsInt(x, z);
                top[z * size + x] = (short) (h - 1);
                colors[z * size + x] = (byte) (flatColor == Integer.MIN_VALUE
                        ? TerrainPalette.colorIndex(h, SEA, TerrainPalette.patchNoise(x, z))
                        : flatColor);
            }
        }
        return new SandboxHeightmap(size, SEA, top, colors);
    }

    /** 平滑值噪声（[0,1)，确定性）。 */
    private static double valueNoise(double x, double z) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        double sx = fx * fx * (3 - 2 * fx);
        double sz = fz * fz * (3 - 2 * fz);
        double n00 = TerrainPalette.hash01(x0, z0);
        double n10 = TerrainPalette.hash01(x0 + 1, z0);
        double n01 = TerrainPalette.hash01(x0, z0 + 1);
        double n11 = TerrainPalette.hash01(x0 + 1, z0 + 1);
        double a = n00 + (n10 - n00) * sx;
        double b = n01 + (n11 - n01) * sx;
        return a + (b - a) * sz;
    }
}
