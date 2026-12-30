package com.yumo233.worldbox.client.render;

/** 一人一份。坐标只用来量步幅和朝向，永远不从姿态反推渲染位置。 */
final class ResidentMotion {
    enum Face { FRONT, RIGHT, BACK, LEFT }

    enum Action {
        IDLE(2), WALK(8), RUN(8), WORK(6), CARRY(4), EAT(6), STRIKE(5), HURT(3);

        final int count;

        Action(int count) { this.count = count; }
    }

    record Pose(Face face, Action action, int frame) {}

    /** 缺失事件用负值。yaw 为世界角度，纯名册没有原地转头信号时用 NaN。 */
    record Signals(float yaw, float mealAge, float workAge, boolean carrying, float swing, float hurt) {
        static final Signals NONE = new Signals(Float.NaN, -1, -1, false, -1, -1);
    }

    private double x, z, dx, dz;
    private double time = Double.NaN;
    private double movedAt = Double.NEGATIVE_INFINITY;
    private double phase, speed;
    private boolean running;
    private Face facing;
    private Pose current;

    double lastSeen() { return time; }

    Pose sample(int id, double tick, double px, double pz, double rightX, double rightZ, Signals signal) {
        double dt = tick - time;
        double vx = px - x, vz = pz - z;
        double distance = Math.sqrt(vx * vx + vz * vz);
        x = px;
        z = pz;
        time = tick;
        // 同一模拟时刻可以旋转镜头，但不推进实体事件，也不积攒暂停期间的位移。
        if (dt == 0 && current != null) {
            facing = orient(dx * rightX + dz * rightZ, dx * rightZ - dz * rightX, facing);
            if (facing != current.face) current = new Pose(facing, current.action, current.frame);
            return current;
        }
        if (!(dt > 0 && dt <= 10) || distance > Math.max(2.0, dt * 1.5)) {
            // 首帧、离屏后重现、时间倒退或位置跳跃都没有一段可以演的路径。
            speed = phase = 0;
            running = false;
            movedAt = Double.NEGATIVE_INFINITY;
            facing = null;
            // 初次没有朝向时面向观察者。
            dx = -rightZ;
            dz = rightX;
        } else if (distance > 0.00001) {
            dx = vx / distance;
            dz = vz / distance;
            speed += (distance / dt - speed) * (movedAt < time - 1.5 ? 1.0 : 1 - Math.exp(-dt / 1.5));
            running = speed >= (running ? 0.145 : 0.185);
            phase += distance / (running ? 2.45 : 1.65);
            phase -= Math.floor(phase);
            movedAt = tick;
        }
        // 停下短暂维持最后一个落脚姿势，期间绝不空转步态。
        boolean moving = tick - movedAt <= 1.5;
        if (!moving && Float.isFinite(signal.yaw)) {
            double yaw = Math.toRadians(signal.yaw);
            dx = -Math.sin(yaw);
            dz = Math.cos(yaw);
        }
        facing = orient(dx * rightX + dz * rightZ, dx * rightZ - dz * rightX, facing);

        if (signal.hurt >= 0) return pose(Action.HURT, signal.hurt);
        if (signal.swing >= 0) return pose(Action.STRIKE, signal.swing);
        if (signal.carrying) return pose(Action.CARRY, moving ? phase : 0);
        if (moving) return pose(running ? Action.RUN : Action.WALK, phase);
        // 与 ResidentPlayerModel 的动作窗口相同，新事件打断旧事件。
        boolean work = signal.workAge >= 0 && signal.workAge < 22;
        if (signal.mealAge >= 0 && signal.mealAge < 28 && (!work || signal.mealAge <= signal.workAge)) {
            return pose(Action.EAT, signal.mealAge / 28.0);
        }
        if (work) return pose(Action.WORK, signal.workAge % 11 / 11.0);
        return pose(Action.IDLE, ((tick + (id & 31) * 7) % 48 + 48) % 48 / 48);
    }

    private Pose pose(Action action, double progress) {
        int step = Math.min(action.count - 1, (int) (progress * action.count));
        if (current == null || current.face != facing || current.action != action || current.frame != step) {
            current = new Pose(facing, action, step);
        }
        return current;
    }

    /** 相机旋转不产生位移。对角线附近保留约 5° 的上次朝向，防止来回翻面。 */
    private static Face orient(double right, double up, Face previous) {
        if (previous != null) {
            double along = switch (previous) {
                case RIGHT -> right;
                case LEFT -> -right;
                case BACK -> up;
                case FRONT -> -up;
            };
            if (along >= 0.64) return previous;
        }
        if (Math.abs(right) > Math.abs(up)) return right > 0 ? Face.RIGHT : Face.LEFT;
        return up > 0 ? Face.BACK : Face.FRONT;
    }
}
