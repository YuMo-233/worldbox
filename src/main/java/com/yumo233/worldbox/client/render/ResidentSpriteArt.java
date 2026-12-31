package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.client.render.ResidentMotion.Action;
import com.yumo233.worldbox.client.render.ResidentMotion.Face;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentJob;

/**
 * 手工像素骨架。每次烘焙独占一个实例，输入输出都是直通 ARGB。
 * 朝向指向屏幕上的运动方向，上方给帽饰留四行，最末一行留空。
 */
final class ResidentSpriteArt {
    private static final int HAT_ROWS = 4;
    static final int WIDTH = 20, HEIGHT = 24 + HAT_ROWS;
    // 每一外观只烘焙一次。每行 16 格，每格透明边也在格内，无须缩小 UV。
    static final int COLUMNS = 16;
    private static final int[] OFFSETS = new int[Action.values().length];
    static final int FRAMES;
    static {
        int size = 0;
        for (Action state : Action.values()) {
            OFFSETS[state.ordinal()] = size;
            size += state.count;
        }
        FRAMES = size * Face.values().length;
    }
    static final int SHEET_WIDTH = COLUMNS * WIDTH;
    static final int SHEET_HEIGHT = (FRAMES + COLUMNS - 1) / COLUMNS * HEIGHT;

    static int index(Face direction, Action state, int step) {
        return (OFFSETS[state.ordinal()] + step) * 4 + direction.ordinal();
    }

    int[] bake() {
        int[] sheet = new int[SHEET_WIDTH * SHEET_HEIGHT];
        for (Face direction : Face.values()) {
            for (Action state : Action.values()) {
                for (int i = 0; i < state.count; i++) {
                    int tile = index(direction, state, i);
                    int from = tile / COLUMNS * HEIGHT * SHEET_WIDTH + tile % COLUMNS * WIDTH;
                    int[] pose = paint(direction, state, i);
                    for (int y = 0; y < HEIGHT; y++) {
                        System.arraycopy(pose, y * WIDTH, sheet, from + y * SHEET_WIDTH, WIDTH);
                    }
                }
            }
        }
        return sheet;
    }

    static final int HEAD = 0, BODY = 1, RIGHT_ARM = 2, LEFT_ARM = 3, RIGHT_LEG = 4, LEFT_LEG = 5;
    // 各部位箱体展开图的左上角，后两行为帽子、夹克、袖子、裤腿。
    private static final int[] U = {0, 16, 40, 32, 0, 16};
    private static final int[] V = {0, 16, 16, 48, 16, 48};
    private static final int[] OUTER_U = {32, 16, 40, 48, 0, 0};
    private static final int[] OUTER_V = {0, 32, 32, 48, 32, 48};
    private static final int[] STEP = {0, 2, 3, 2, 0, -2, -3, -2};
    private static final int[] LIFT = {1, 1, 0, 0, 0, 0, 0, 1};
    private static final int[] WORK = {0, 2, 3, 1, -1, -1};
    private static final int[] EAT = {0, 2, 3, 2, 3, 1};
    private static final int[] STRIKE = {-2, -1, 3, 4, 1};
    private static final int[] CHEST_ROWS = {0, 2, 4, 6, 8, 10, 11};
    private static final int[] CHEST_COLS = {0, 2, 3, 4, 5, 7};
    private static final int[] LEG_ROWS = {0, 3, 5, 8, 11};
    private static final int[] SLEEVE_ROWS = {0, 2, 5, 7, 9, 11};
    private static final int GOLD = 0xffe6bc62, LEATHER = 0xff855336, PALE_FUR = 0xffc2a37d;

    enum Era {
        HIDE, LINEN, WOOL, GILDED;

        static Era forTier(int tier) {
            return switch (tier) {
                case 2 -> LINEN;
                case 3 -> WOOL;
                default -> tier >= 4 ? GILDED : HIDE;
            };
        }
    }

    static float scale(ResidentJob job) {
        return job == ResidentJob.CHILD ? 0.62f : 1.0f;
    }

    private final int[] skin;
    private final boolean slim, bone, armored, zombie, legacy, hat;
    private final ResidentJob outfit;
    private final Era era;
    private final ResidentAppearance appearance;
    private int[] pixels;
    private Face face;
    private Action action;
    private int frame, side, stride, lean, bob;

    ResidentSpriteArt(int[] skin, boolean slim, boolean bone, boolean armored, boolean zombie) {
        this(skin, slim, bone, zombie, armored ? ResidentJob.WARRIOR : ResidentJob.NONE, Era.LINEN);
    }

    ResidentSpriteArt(int[] skin, boolean slim, boolean bone, boolean zombie, ResidentJob outfit, Era era) {
        this(skin, slim, bone, zombie, outfit, era, null);
    }

    ResidentSpriteArt(int[] skin, boolean slim, boolean bone, boolean zombie, ResidentJob outfit, Era era,
                      ResidentAppearance appearance) {
        if (skin.length != 64 * 32 && skin.length != 64 * 64) throw new IllegalArgumentException("skin");
        this.skin = skin;
        this.legacy = skin.length == 64 * 32;
        this.slim = slim && !legacy && !bone;
        this.bone = bone;
        this.armored = outfit == ResidentJob.WARRIOR;
        this.zombie = zombie;
        this.hat = !legacy || hasLegacyHat(skin);
        this.outfit = outfit;
        this.era = era;
        this.appearance = bone || zombie || armored ? null : appearance;
    }

    private static boolean hasLegacyHat(int[] source) {
        // 原版旧皮肤的全不透明右半区是无帽占位。
        for (int y = 0; y < 32; y++) {
            for (int x = 32; x < 64; x++) {
                if ((source[y * 64 + x] >>> 24) < 128) return true;
            }
        }
        return false;
    }

    /** x、y 是展开图中所选面的局部坐标。侧面先选箱体深度，旧皮左肢再镜像右肢。 */
    int texel(int part, Face plane, int x, int y, boolean top) {
        boolean mirror = (legacy || bone) && (part == LEFT_ARM || part == LEFT_LEG);
        if (mirror) part--;
        int width = part <= BODY ? 8 : bone ? 2 : slim && part <= LEFT_ARM ? 3 : 4;
        int depth = part == HEAD ? 8 : bone && part > BODY ? 2 : 4;
        boolean profile = plane == Face.RIGHT || plane == Face.LEFT;
        if (mirror) {
            x = (profile ? depth : width) - x - 1;
            if (profile) plane = plane == Face.RIGHT ? Face.LEFT : Face.RIGHT;
        }
        int start = top || plane == Face.FRONT ? depth : plane == Face.BACK ? 2 * depth + width
                : plane == Face.LEFT ? depth + width : 0;
        int index = (y + (top ? 0 : depth)) * 64 + start + x;
        int base = skin[V[part] * 64 + U[part] + index] | 0xff000000;
        if (bone || zombie || (part == HEAD ? !hat : legacy)) return base;
        int overlay = skin[OUTER_V[part] * 64 + OUTER_U[part] + index];
        return mix(base, overlay, overlay >>> 24);
    }

    private static int mix(int from, int to, int amount) {
        int k = 255 - amount;
        int red = ((from >>> 16 & 255) * k + (to >>> 16 & 255) * amount + 127) / 255;
        int green = ((from >>> 8 & 255) * k + (to >>> 8 & 255) * amount + 127) / 255;
        int blue = ((from & 255) * k + (to & 255) * amount + 127) / 255;
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    private static int light(int color, int strength) {
        return strength < 0 ? mix(color, 0xff24203f, -strength) : mix(color, 0xffffe8a0, strength);
    }

    private void dot(int x, int y, int color) {
        y += HAT_ROWS;
        if (x > 0 && x < WIDTH - 1 && y > 0 && y < HEIGHT - 1) pixels[y * WIDTH + x] = color;
    }

    int[] paint(Face direction, Action state, int step) {
        face = direction;
        action = state;
        frame = step;
        pixels = new int[WIDTH * HEIGHT];
        side = face == Face.RIGHT ? 1 : face == Face.LEFT ? -1 : 0;
        int gait = action == Action.CARRY ? frame * 2 : frame;
        boolean running = action == Action.RUN;
        boolean walking = running || action == Action.WALK || action == Action.CARRY;
        stride = walking ? STEP[gait] : 0;
        int duck = (action == Action.WORK && frame >= 3 || action == Action.EAT && (frame == 2 || frame == 4)) ? 1 : 0;
        bob = duck + (action == Action.IDLE && frame == 1 || walking && Math.abs(stride) == 3 ? 1 : 0);
        int tilt = action == Action.HURT && frame < 2 ? -1 : running || duck > 0 || action == Action.STRIKE && frame == 2 ? 1 : 0;
        lean = (side != 0 ? side : face == Face.FRONT ? -1 : 1) * tilt;
        if (side == 0 && running) lean = 0;
        boolean nearRight = side >= 0;
        int feet = (!walking || action == Action.CARRY && frame == 0) ? -1 : gait;
        leg(!nearRight, feet);
        leg(nearRight, feet);
        if (side != 0 || face == Face.BACK) arm(!nearRight);
        if (face == Face.BACK) arm(nearRight);
        torso();
        if (side == 0 && face == Face.FRONT) arm(false);
        head();
        if (face != Face.BACK) arm(nearRight);
        if (action == Action.CARRY && face != Face.BACK) block();
        headwear();
        outline();
        return pixels;
    }

    private void head() {
        int ox = 6 + lean;
        int oy = 2 + bob;
        // 顶面一排，从脑后到额前。侧脸保留朝向一侧的眼睛，不把整张正脸翻过去。
        for (int i = 0; i < 8; i++) {
            int tx = face == Face.BACK ? 7 - i : i;
            int tu = side == 0 ? tx : side > 0 ? 1 : 6;
            int tv = side == 0 ? (face == Face.BACK ? 3 : 4) : (side > 0 ? i : 7 - i);
            if (i > 0 && i < 7) dot(ox + i, oy, light(headTexel(Face.FRONT, tu, tv, true), i < 5 ? 62 : 16));
            for (int j = 0; j < 8; j++) {
                if (j == 7 && (i == 0 || i == 7)) continue;
                boolean eye = side > 0 && i >= 5 || side < 0 && i <= 2;
                int u = eye ? (side > 0 ? i - 5 : i + 5) : side > 0 ? i * 7 / 4 : side < 0 ? (i - 3) * 7 / 4 : i;
                int color = headTexel(eye ? Face.FRONT : face, u, j, false);
                int value = j == 7 ? -85 : i == 7 ? -80 : i == 6 ? -30 : i == 0 || j == 0 ? 33 : 0;
                if (side != 0 && !eye) value -= 30;
                if (action == Action.HURT && frame == 0) color = mix(color, 0xffff7151, 92);
                dot(ox + i, oy + 1 + j, light(color, value));
            }
        }
    }

    private int headTexel(Face plane, int x, int y, boolean top) {
        var hairPlane = top ? ResidentHairArt.Plane.TOP : switch (plane) {
            case FRONT -> ResidentHairArt.Plane.FRONT;
            case RIGHT -> ResidentHairArt.Plane.RIGHT;
            case LEFT -> ResidentHairArt.Plane.LEFT;
            case BACK -> ResidentHairArt.Plane.BACK;
        };
        return ResidentHairArt.color(appearance, hairPlane, x, y, texel(HEAD, plane, x, y, top));
    }

    private void torso() {
        int cols = side == 0 ? 6 : 4;
        for (int j = 0; j < 7; j++) {
            int ox = 10 - cols / 2 + (j < 4 ? lean : 0);
            for (int i = 0; i < cols; i++) {
                int c = texel(BODY, face, side == 0 ? CHEST_COLS[i] : i, CHEST_ROWS[j], false);
                if (armored) {
                    // 保留领口与衣摆。冷铁板分脊，腰带扣和肩甲分别落高光。
                    if (j < 5 && (j >= 2 || i == 0 || i == cols - 1)) {
                        c = j == 4 ? 0xff647189 : i < cols / 2 ? 0xffced7d8 : 0xff939eb2;
                    }
                    if (era == Era.HIDE && j < 5) c = i < cols / 2 ? 0xffab703b : 0xff6c4029;
                    if (j == 5) c = i == 2 && face == Face.FRONT ? 0xfff3bb5c : 0xff513c4a;
                } else {
                    c = torsoClothes(c, i, j, cols);
                }
                if (era == Era.GILDED && j == 6) c = GOLD;
                int shade = j < 2 ? -98 : i == 0 ? 22 : i == cols - 1 || j == 6 ? -80 : 0;
                dot(ox + i, 10 + j + bob, light(c, shade));
            }
        }
    }

    private int torsoClothes(int skinColor, int x, int y, int cols) {
        int base = fabric(skinColor, x, y);
        return switch (outfit) {
            case HUNTER -> y < 3 && (side != 0 || (face == Face.BACK ? cols - 1 - x : x) <= 3 - y)
                    ? (x + y) % 3 == 0 ? PALE_FUR : LEATHER : base;
            case BUILDER -> {
                boolean inside = side != 0 || x > 0 && x < cols - 1;
                if (face != Face.BACK && inside && y >= 2) {
                    yield y == 5 ? 0xff693d2e : y == 4 && x == 2 ? 0xffc08557 : LEATHER;
                }
                yield y == 4 || y < 2 && (x == 1 || x == cols - 2) ? LEATHER : base;
            }
            case COOK -> y == 1 ? 0xffaa3232 : 0xfffaf0dc;
            case MAGE -> x == 1 ? GOLD : 0xff633684;
            case WOODCUTTER -> plaid(x, y);
            default -> base;
        };
    }

    private int fabric(int source, int x, int y) {
        int color = switch (era) {
            case HIDE -> (x + y * 2) % 5 == 0 ? PALE_FUR : LEATHER;
            case LINEN -> y % 3 == 0 ? 0xffd0bd9b : 0xffac9d80;
            case WOOL -> y % 3 == 0 ? 0xffa4b3b1 : 0xff657f89;
            case GILDED -> (x + y) % 4 == 0 ? 0xff8c7396 : 0xff605a7d;
        };
        return mix(source, color, era == Era.HIDE ? 205 : 176);
    }

    private static int plaid(int x, int y) {
        if (x % 3 == 0 && y % 3 == 0) return 0xffe17a69;
        return x % 3 == 0 || y % 3 == 0 ? 0xffae423c : 0xff692930;
    }

    private void headwear() {
        int x = 6 + lean;
        int y = 2 + bob;
        switch (outfit) {
            case HUNTER -> {
                hatRow(x, y + 1, 8, 0xff724628);
                int feather = x + (side < 0 ? 6 : 1);
                for (int i = 0; i < 5; i++) {
                    int u = feather + (side < 0 ? 1 : -1) * (i / 2);
                    dot(u, y - i, i < 2 ? 0xffc96932 : 0xffffdb9d);
                    if (i == 2 || i == 3) dot(u + 1, y - i, 0xffb94d2e);
                }
            }
            case BUILDER -> {
                hatRow(x, y + 1, 8, 0xffb54a1b);
                hatRow(x, y, 8, 0xffe58d2c);
                hatRow(x + 1, y - 1, 6, 0xffffbe56);
                hatRow(x + (side > 0 ? -2 : 8), y + 2, 2, 0xffdb6d20);
            }
            case WOODCUTTER -> {
                hatRow(x + 1, y - 1, 6, 0xffa23c34);
                hatRow(x, y, 8, 0xff722c30);
                hatRow(x + side * 2, y + 1, 8, 0xff4a2b22);
            }
            case WARRIOR -> {
                if (era == Era.HIDE) {
                    hatRow(x + 1, y - 1, 6, 0xffb3774b);
                    hatRow(x, y, 8, 0xff83462a);
                    hatRow(x, y + 1, 8, 0xff573424);
                    dot(x + 3, y + 1, GOLD);
                    break;
                }
                hatRow(x + 1, y - 1, 6, 0xffe1edf5);
                hatRow(x, y, 8, 0xffa5b5c7);
                hatRow(x, y + 1, 8, 0xff8897ae);
                hatRow(x, y + 2, 8, 0xff57617c);
                for (int row = 3; row <= 6; row++) {
                    dot(x, y + row, 0xffcfdae1);
                    dot(x + 7, y + row, 0xff708098);
                }
            }
            case FARMER -> {
                hatRow(x + 2, y - 2, 4, 0xffe8c86d);
                hatRow(x + 1, y - 1, 6, 0xffb9823c);
                hatRow(x - 2, y, 12, 0xffdbac55);
                hatRow(x - 1, y + 1, 10, 0xffa4743c);
            }
            case MINER -> {
                hatRow(x + 1, y - 1, 6, 0xff64758a);
                hatRow(x, y, 8, 0xff4b5767);
                hatRow(x, y + 1, 8, 0xff46393a);
                if (face != Face.BACK) {
                    int lens = x + 3 + side * 4;
                    hatRow(lens, y, 2, 0xffbc8b47);
                    hatRow(lens, y + 1, 2, 0xffffe495);
                }
            }
            case COOK -> {
                hatRow(x + 1, y - 4, 6, 0xfffff8dd);
                hatRow(x, y - 3, 8, 0xfff7f3e7);
                hatRow(x, y - 2, 8, 0xffede7d3);
                hatRow(x + 1, y - 1, 6, 0xffe9e3ce);
                hatRow(x, y, 8, 0xffc6c3b9);
                dot(x + 2, y - 2, 0xffd0ccc7);
                dot(x + 5, y - 2, 0xffd0ccc7);
            }
            case MAGE -> {
                int bend = side == 0 ? (face == Face.FRONT ? 1 : -1) : side;
                hatRow(x + 3 + 2 * bend, y - 4, 2, 0xffbb81db);
                hatRow(x + 2 + bend, y - 3, 4, 0xffa86cc9);
                hatRow(x + 1, y - 2, 6, 0xff81479c);
                hatRow(x, y - 1, 8, 0xff66377f);
                hatRow(x - 2, y, 12, 0xff522963);
                if (face == Face.FRONT) dot(x + 3, y - 1, GOLD);
            }
            default -> { }
        }
    }

    private void hatRow(int x, int y, int width, int color) {
        for (int i = 0; i < width; i++) {
            dot(x + i, y, light(color, i == 0 ? 20 : i >= width - 2 ? -48 : 0));
        }
    }

    private void leg(boolean right, int gait) {
        int part = right ? RIGHT_LEG : LEFT_LEG;
        int sign = right ? 1 : -1;
        int lift = gait < 0 ? 0 : LIFT[(gait + (right ? 0 : 4)) % 8] * (action == Action.RUN ? 2 : 1);
        int swing = stride * sign;
        int cols = bone && !armored ? 2 : 3;
        int base = side == 0 ? ((face == Face.FRONT) == right ? 7 : 10) : (right == (side > 0) ? 9 : 8);
        if (cols == 2 && base < 9) base++;
        if (side == 0 && action == Action.RUN && swing > 0) base += base < 9 ? -1 : 1;
        int move = side * (swing + (action == Action.RUN ? Integer.signum(swing) : 0));
        int sole = 21 - lift;
        for (int y = 17; y <= sole; y++) {
            int j = y == sole ? 4 : y - 17;
            int ox = base + Math.round(move * (y - 16) / (float) (sole - 16));
            if (y == 18 && action == Action.RUN && lift > 0) ox += side;
            for (int i = 0; i < cols; i++) {
                int u = bone ? Math.min(i, 1) : i == 2 ? 3 : i;
                int c = texel(part, face, u, LEG_ROWS[j], false);
                if (armored) c = era == Era.HIDE ? 0xff543426 : j == 0 ? 0xff53627b : j == 4 ? 0xff5d677e : j == 3 ? 0xffd6d9d3 : 0xff8998ab;
                int shade = j == 0 || j == 4 ? -85 : i == 0 ? 24 : -36;
                if (side != 0 && right != (side > 0)) shade -= 64;
                if (side == 0 && swing < 0) shade -= 32;
                if (side == 0 && base < 9 && i == cols - 1 && j > 0) shade -= 76;
                dot(ox + i, y, light(c, shade));
                if (y == sole && side != 0 && i == (side > 0 ? cols - 1 : 0)) {
                    dot(ox + i + side, y, light(c, -65));
                }
            }
        }
    }

    private void arm(boolean right) {
        int part = right ? RIGHT_ARM : LEFT_ARM;
        int edge = side == 0 ? ((face == Face.FRONT) == right ? -1 : 1) : side;
        int cols = bone && !armored ? 1 : slim && !armored ? 2 : 3;
        int shoulder = side == 0 ? (edge < 0 ? 7 - cols : 13) : (side > 0 ? 8 : 9);
        int swing = (right ? -1 : 1) * stride;
        int reach = side == 0 ? 0 : swing;
        int lift = side == 0 ? Math.max(0, swing) : Math.abs(swing) / 2;
        if (action == Action.RUN && swing > 0) lift++;
        if (zombie) { reach = 4; lift = 4; }
        if (action == Action.EAT) {
            reach = right ? EAT[frame] + 1 : 1;
            lift = right ? 2 * EAT[frame] + 1 : 2;
        } else if (action == Action.WORK) {
            reach = right ? Math.max(1, WORK[frame] + 1) : 1;
            lift = right ? WORK[frame] + 4 : 2;
        } else if (action == Action.CARRY) {
            reach = 3;
            lift = 2;
        } else if (action == Action.STRIKE) {
            reach = right ? STRIKE[frame] * (side != 0 ? 2 : 1) : -1;
            lift = right ? (frame < 2 ? 6 : frame == 2 ? 4 : 3) : 2;
        } else if (action == Action.HURT) {
            reach = frame == 1 ? -2 : -1;
            lift = frame == 2 ? 1 : 3;
        }
        int dx = side == 0 ? -edge * reach : side * reach;
        int dy = 5 - lift;
        int start = shoulder + lean;
        int startY = 12 + bob;
        // 上臂和前臂在肘部折转。抬手时袖口沿前臂走，手掌最后覆盖。
        int elbowX = lift > 2 && side == 0 ? edge : dx / 2;
        int elbowY = 2;
        for (int j = 0; j < 6; j++) {
            int x = start + (j <= 2 ? Math.round(elbowX * j / 2f) : elbowX + Math.round((dx - elbowX) * (j - 2) / 3f));
            int y = startY + (j <= 2 ? Math.round(elbowY * j / 2f) : elbowY + Math.round((dy - elbowY) * (j - 2) / 3f));
            for (int i = 0; i < cols; i++) {
                int u = bone ? Math.min(i, 1) : i == cols - 1 ? (slim && side == 0 ? 2 : 3) : i;
                int c = texel(part, face, u, SLEEVE_ROWS[j], false);
                if (armored && j < 5) c = era == Era.HIDE ? LEATHER : j == 0 ? 0xffe5e7df : j == 2 ? 0xff637082 : 0xff95a7bb;
                if (!armored && j < 4) {
                    c = outfit == ResidentJob.WOODCUTTER ? plaid(i, j) : fabric(c, i, j);
                    if (outfit == ResidentJob.HUNTER && right && j < 3) c = j == 1 ? PALE_FUR : LEATHER;
                }
                if (era == Era.GILDED && j == (armored ? 4 : 3)) c = GOLD;
                int shade = j == 0 ? 48 : i == cols - 1 ? -50 : 0;
                if (side != 0 && right != (side > 0)) shade -= 64;
                if (side == 0 && edge > 0) shade -= 32;
                dot(x + i, y, light(c, shade));
            }
        }
    }

    /** 仅同步的施工方块触发此姿势；保留木箱的顶面和侧脊，不推断库存。 */
    private void block() {
        int ox = 8 + side * 4;
        int oy = 13 + bob;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int c = y == 0 ? 0xfff4c276 : x == 3 ? 0xff653f40 : y == 3 ? 0xff885042 : 0xffc9814e;
                dot(ox + x, oy + y, c);
            }
        }
    }

    private void outline() {
        int[] fill = pixels.clone();
        for (int y = 1; y < HEIGHT - 1; y++) {
            for (int x = 1; x < WIDTH - 1; x++) {
                int p = y * WIDTH + x;
                if (fill[p] != 0) continue;
                int neighbor = fill[p - WIDTH];
                if (neighbor == 0) neighbor = fill[p - 1];
                if (neighbor == 0) neighbor = fill[p + 1];
                if (neighbor == 0) neighbor = fill[p + WIDTH];
                if (neighbor != 0) pixels[p] = mix(neighbor, 0xff191733, y == HEIGHT - 2 ? 226 : 194);
            }
        }
    }
}
