package com.yumo233.worldbox.advisor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.SimControl;

/** 只保存服务端已经接受的待办。读取时不重发命令，也不重新推断下单时的敌我关系。 */
final class AdvisorSave {
    private static final int VERSION = 1;

    private AdvisorSave() {}

    static byte[] encode(SimControl sim) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeLong(sim.seed());
            out.writeLong(sim.day());
            Plans.write(sim, out);
            PendingOrders.write(sim, out);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("参谋待办编码失败", e);
        }
    }

    static void restore(SimControl sim, byte[] data) {
        Plans.clear();
        PendingOrders.clear();
        if (data.length == 0) return;
        try (var in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != VERSION || in.readLong() != sim.seed() || in.readLong() != sim.day()) {
                throw new IOException("待办与存档版本、棋盘或日期不符");
            }
            Plans.read(sim, in);
            PendingOrders.read(sim, in);
            if (in.available() != 0) throw new IOException("待办末尾有多余数据");
        } catch (IOException | RuntimeException e) {
            Plans.clear();
            PendingOrders.clear();
            throw new IllegalArgumentException("参谋待办解码失败", e);
        }
    }

    static int count(DataInputStream in, int max) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) throw new IOException("待办数量越界");
        return count;
    }

    static void strings(DataOutputStream out, List<String> values) throws IOException {
        out.writeInt(values.size());
        for (String value : values) out.writeUTF(value);
    }

    static List<String> strings(DataInputStream in) throws IOException {
        int size = count(in, 256);
        List<String> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) values.add(in.readUTF());
        return List.copyOf(values);
    }

    static void army(DataOutputStream out, ArmyDirective order) throws IOException {
        out.writeInt(order.armyId());
        out.writeInt(order.targetCityId());
        out.writeInt(order.targetPolityId());
        out.writeUTF(order.mode().id());
    }

    static ArmyDirective army(DataInputStream in) throws IOException {
        return new ArmyDirective(in.readInt(), in.readInt(), in.readInt(), ArmyOrderMode.parse(in.readUTF()));
    }
}
