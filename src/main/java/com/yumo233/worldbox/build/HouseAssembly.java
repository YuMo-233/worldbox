package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import com.archigenx.gen.Generator;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** 以入口下半为原点，局部北向出门。体素化完成后只允许刚体变换。 */
record HouseAssembly(List<Cell> cells, int left, int right, int depth) {
    record Cell(int x, int y, int z, BlockState state, boolean roof, boolean trim) {
        Cell rotate(Rotation turn) {
            int dx = switch (turn) {
                case NONE -> x;
                case CLOCKWISE_90 -> -z;
                case CLOCKWISE_180 -> -x;
                case COUNTERCLOCKWISE_90 -> z;
            };
            int dz = switch (turn) {
                case NONE -> z;
                case CLOCKWISE_90 -> x;
                case CLOCKWISE_180 -> -z;
                case COUNTERCLOCKWISE_90 -> -x;
            };
            return new Cell(dx, y, dz, state.rotate(turn), roof, trim);
        }
    }

    static Rotation turn(Direction facing) {
        return switch (facing) {
            case NORTH -> Rotation.NONE;
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException("住宅门须水平");
        };
    }

    static HouseAssembly read(Generator.Plan plan) {
        if (plan.entranceIndex() < 0) return null;
        var entry = plan.blocks().get(plan.entranceIndex());
        BlockState lower = Generator.previewState(entry);
        if (lower == null || !lower.is(Blocks.OAK_DOOR) || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) return null;
        Rotation north = switch (lower.getValue(DoorBlock.FACING)) {
            case EAST -> Rotation.COUNTERCLOCKWISE_90;
            case WEST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            default -> Rotation.NONE;
        };
        List<Cell> cells = new ArrayList<>(plan.blocks().size());
        int left = 0, right = 0, depth = 0;
        boolean upper = false, roof = false;
        for (var raw : plan.blocks()) {
            if (raw.y < 0) continue; // 地坪与基柱由 CityLayout 统一记账。
            BlockState state = Generator.previewState(raw);
            if (state == null || state.isAir()) throw new IllegalStateException("住宅出现未解析的方块 " + raw.blockId);
            Cell c = new Cell(raw.x - entry.x, raw.y, raw.z - entry.z, state,
                    raw.isRoof(), "templateTrim".equals(raw.kind)).rotate(north);
            if (c.z == 1 && c.x == 0 && c.y < 2) return null;
            if (c.x == 0 && c.z == 0 && c.y == 1) {
                upper = c.state.is(Blocks.OAK_DOOR) && c.state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                        && c.state.getValue(DoorBlock.FACING) == Direction.NORTH
                        && c.state.getValue(DoorBlock.HINGE) == lower.getValue(DoorBlock.HINGE);
            }
            if (!c.roof && !c.trim) {
                left = Math.max(left, -c.x);
                right = Math.max(right, c.x);
                depth = Math.max(depth, c.z + 1);
            }
            roof |= c.roof;
            cells.add(c);
        }
        return upper && roof ? new HouseAssembly(List.copyOf(cells), left, right, depth) : null;
    }

    boolean fits(int size, int door, int maxDepth) {
        if (left > door || right >= size - door || depth > maxDepth || depth < 3) return false;
        for (Cell c : cells) {
            if (!c.roof && !c.trim && c.z < 0) return false;
        }
        return true;
    }

    /** 入口间在宅地内的单间投影。只提交墙线和门段，柱、分窗、檐口、屋脊仍完全由原库组合。 */
    static JsonArray bay(int width, int depth, int door) {
        JsonArray lines = new JsonArray();
        double east = width - .5, back = depth - .5;
        line(lines, "wall", .5, .5, door, .5);
        line(lines, "door", door, .5, door + 1, .5);
        line(lines, "wall", door + 1, .5, east, .5);
        line(lines, "wall", east, .5, east, back);
        line(lines, "wall", east, back, .5, back);
        line(lines, "wall", .5, back, .5, .5);
        return lines;
    }

    private static void line(JsonArray lines, String role, double x1, double z1, double x2, double z2) {
        JsonObject geometry = new JsonObject();
        geometry.addProperty("type", "line");
        geometry.add("start", point(x1, z1));
        geometry.add("end", point(x2, z2));
        JsonObject component = new JsonObject();
        component.addProperty("category", role);
        component.add("geometry", geometry);
        lines.add(component);
    }

    private static JsonArray point(double x, double z) {
        JsonArray point = new JsonArray();
        point.add(x);
        point.add(z);
        return point;
    }
}
