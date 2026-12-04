package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * M5 门禁 M5-3 的纯逻辑单测：{@link SculptPlan} 的半径形状、边界夹紧、undo 往返、{@link SculptUndoStack} 栈深。
 */
class SculptPlanTest {

    private static final int SIZE = 512;
    private static final int MIN_TOPDOWN = 40;
    private static final int MAX_TOPDOWN = 95;

    /** 一块平地上的高度表。 */
    private static SculptPlan.Heights flat(int height) {
        return (x, z) -> height;
    }

    @Test
    void radiusShapeIsACircleWithinTenPercent() {
        SculptPlan.Result result = SculptPlan.plan(SIZE, 256, 256, 8, SculptPlan.Mode.RAISE, 4,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN);

        double expected = Math.PI * 8 * 8;
        int changed = result.changedColumns();
        assertTrue(changed >= expected * 0.9 && changed <= expected * 1.1,
                "半径 8 圆的列数应接近 πr²（" + expected + "），实际 " + changed);
        assertEquals(result.columns().size(), changed, "平地上每一列都该真的变高");
        for (SculptPlan.Column column : result.columns()) {
            int dx = column.x() - 256;
            int dz = column.z() - 256;
            assertTrue(dx * dx + dz * dz <= 64, "列 (" + column.x() + "," + column.z() + ") 在半径外");
            assertEquals(70, column.oldTop());
            assertEquals(74, column.newTop());
        }
        assertEquals(0, result.clamped(), "70+4 没碰到边界，不该有夹紧");
        assertEquals(0, result.skipped());
    }

    @Test
    void raiseIsClampedAtMaxWithCorrectCount() {
        SculptPlan.Result result = SculptPlan.plan(SIZE, 256, 256, 8, SculptPlan.Mode.RAISE, 8,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(93), SculptPlan.NOTHING_FORBIDDEN);

        assertTrue(result.columns().size() > 0);
        for (SculptPlan.Column column : result.columns()) {
            assertEquals(95, column.newTop(), "中心 93 抬 8 应被夹到 95");
        }
        assertEquals(result.columns().size(), result.clamped(), "每一列都该计一次夹紧");
        assertEquals(result.columns().size(), result.changedColumns());
    }

    @Test
    void lowerIsClampedAtMin() {
        SculptPlan.Result result = SculptPlan.plan(SIZE, 100, 100, 4, SculptPlan.Mode.LOWER, 10,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(41), SculptPlan.NOTHING_FORBIDDEN);

        for (SculptPlan.Column column : result.columns()) {
            assertEquals(40, column.newTop());
        }
        assertEquals(result.columns().size(), result.clamped());
        assertEquals(result.columns().size(), result.changedColumns(), "41 被压到 40，每列都变了");
    }

    @Test
    void flattenUsesCenterHeight() {
        int centerHeight = 80;
        SculptPlan.Heights heights = (x, z) -> (x == 200 && z == 200) ? centerHeight
                : ((x + z) % 2 == 0 ? 60 : 90);
        SculptPlan.Result result = SculptPlan.plan(SIZE, 200, 200, 3, SculptPlan.Mode.FLATTEN, 1,
                MIN_TOPDOWN, MAX_TOPDOWN, heights, SculptPlan.NOTHING_FORBIDDEN);

        assertTrue(result.columns().size() > 0);
        for (SculptPlan.Column column : result.columns()) {
            assertEquals(centerHeight, column.newTop(), "flatten 应把整片压到中心高度");
        }
    }

    @Test
    void applyThenUndoRestoresEveryCell() {
        int[] tops = new int[SIZE * SIZE];
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                tops[z * SIZE + x] = 50 + ((x * 7 + z * 13) % 40);
            }
        }
        SculptPlan.Result result = SculptPlan.plan(SIZE, 300, 300, 12, SculptPlan.Mode.RAISE, 6,
                MIN_TOPDOWN, MAX_TOPDOWN, (x, z) -> tops[z * SIZE + x], SculptPlan.NOTHING_FORBIDDEN);

        int[] applied = SculptPlan.apply(tops, SIZE, result);
        assertTrue(!Arrays.equals(tops, applied), "apply 后应该真的变了");
        assertArrayEquals(tops, SculptPlan.undo(applied, SIZE, result), "undo 应逐格复原");
    }

    @Test
    void forbiddenColumnsAndOutsideBoardAreSkipped() {
        // 圆心贴边：半径 4 的圆有一部分在盘外。
        SculptPlan.Result edge = SculptPlan.plan(SIZE, 1, 1, 4, SculptPlan.Mode.RAISE, 2,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN);
        assertTrue(edge.skipped() > 0, "贴边圆应有盘外列被跳过");
        for (SculptPlan.Column column : edge.columns()) {
            assertTrue(column.x() >= 0 && column.z() >= 0 && column.x() < SIZE && column.z() < SIZE);
        }

        // 有城保护：圆心那一列禁改。
        SculptPlan.Result guarded = SculptPlan.plan(SIZE, 256, 256, 3, SculptPlan.Mode.RAISE, 2,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), (x, z) -> x == 256 && z == 256);
        assertEquals(1, guarded.skipped());
        for (SculptPlan.Column column : guarded.columns()) {
            assertTrue(!(column.x() == 256 && column.z() == 256));
        }
    }

    @Test
    void invalidArgumentsThrow() {
        assertThrows(IllegalArgumentException.class, () -> SculptPlan.plan(0, 0, 0, 1,
                SculptPlan.Mode.RAISE, 1, 40, 95, flat(70), SculptPlan.NOTHING_FORBIDDEN));
        assertThrows(IllegalArgumentException.class, () -> SculptPlan.plan(SIZE, 0, 0, 0,
                SculptPlan.Mode.RAISE, 1, 40, 95, flat(70), SculptPlan.NOTHING_FORBIDDEN));
        assertThrows(IllegalArgumentException.class, () -> SculptPlan.plan(SIZE, 0, 0, 1,
                SculptPlan.Mode.RAISE, 1, 95, 40, flat(70), SculptPlan.NOTHING_FORBIDDEN));
    }

    @Test
    void modeParseIsCaseInsensitive() {
        assertSame(SculptPlan.Mode.RAISE, SculptPlan.Mode.parse("raise"));
        assertSame(SculptPlan.Mode.LOWER, SculptPlan.Mode.parse("LOWER"));
        assertSame(SculptPlan.Mode.FLATTEN, SculptPlan.Mode.parse("flatten"));
        assertEquals(null, SculptPlan.Mode.parse("nope"));
        assertEquals(null, SculptPlan.Mode.parse(null));
    }

    @Test
    void undoStackKeepsDepthEightAndDropsOldest() {
        SculptUndoStack stack = new SculptUndoStack();
        assertEquals(0, stack.depth());

        SculptPlan.Result first = SculptPlan.plan(SIZE, 10, 10, 1, SculptPlan.Mode.RAISE, 1,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN);
        assertSame(null, stack.push(first));
        for (int i = 2; i <= SculptUndoStack.MAX_DEPTH; i++) {
            assertSame(null, stack.push(SculptPlan.plan(SIZE, 10 + i, 10, 1, SculptPlan.Mode.RAISE, 1,
                    MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN)), "第 " + i + " 次不该挤掉");
        }
        assertEquals(8, stack.depth());

        SculptPlan.Result ninth = SculptPlan.plan(SIZE, 99, 99, 1, SculptPlan.Mode.RAISE, 1,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN);
        SculptPlan.Result dropped = stack.push(ninth);
        assertSame(first, dropped, "第 9 次应丢掉最旧的第一次");
        assertEquals(8, stack.depth());

        assertSame(ninth, stack.pop());
        assertEquals(7, stack.depth());
        assertNotNull(stack.pop());
    }

    @Test
    void undoStackPopOnEmptyReturnsNullAndClearWorks() {
        SculptUndoStack stack = new SculptUndoStack();
        assertSame(null, stack.pop());
        stack.push(SculptPlan.plan(SIZE, 0, 0, 1, SculptPlan.Mode.RAISE, 1,
                MIN_TOPDOWN, MAX_TOPDOWN, flat(70), SculptPlan.NOTHING_FORBIDDEN));
        stack.clear();
        assertEquals(0, stack.depth());
    }
}