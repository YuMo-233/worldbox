package com.yumo233.worldbox.net;

import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GameRules;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 对局界面的<b>状态包</b>（服务端 → 客户端）。
 *
 * <p>{@code SimSnapshot} 里没有规则，也没有阶段 / 剩余人数，所以设置界面、状态条只能靠这一份包。
 * 服务端在状态变（阶段流转、人数变、规则变、暂停/恢复、回执产生）时推一份；客户端按最新一份渲染。</p>
 *
 * @param phase        阶段序号：0 等待 / 1 选点 / 2 进行 / 3 结束（和 {@code SimSnapshot} 一致）
 * @param round        第几局
 * @param day          第几天
 * @param speed        当前模拟速度（0 = 时间按停）
 * @param participants 本局参与人数
 * @param placed       已选落点的人数
 * @param survivors    还剩几个王国（还有城的才算活着）
 * @param paused       时间是不是按停的
 * @param canControl   发包的人（以及界面上的操作者）能不能改：房主或上帝
 * @param aiCanDeclareWarOnPlayer  AI 能否主动向玩家王国宣战（item 303 开关；false = ADR 0020 v1 硬关）
 * @param fields       界面可编辑的规则，每项 {@code key|value}（value 是当前值，按规则原文存）
 * @param ruleLines    完整规则文本（{@code GameRules.describeLines()}），给界面「当前规则」那一段
 * @param message      最近一次动作的回执文案（成功/失败），给发起人看；没有就是空串
 */
public record GameUiStatePayload(
        int phase,
        int round,
        long day,
        int speed,
        int participants,
        int placed,
        int survivors,
        boolean paused,
        boolean canControl,
        boolean aiCanDeclareWarOnPlayer,
        List<String> fields,
        List<String> ruleLines,
        String message) implements CustomPacketPayload {

    public static final int PHASE_IDLE = 0;
    public static final int PHASE_PLACING = 1;
    public static final int PHASE_RUNNING = 2;
    public static final int PHASE_ENDED = 3;

    public static final CustomPacketPayload.Type<GameUiStatePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "game_ui_state"));

    public static final StreamCodec<FriendlyByteBuf, GameUiStatePayload> STREAM_CODEC =
            StreamCodec.of(GameUiStatePayload::write, GameUiStatePayload::read);

    private static final int TEXT_LIMIT = 128;
    private static final int LINE_LIMIT = 256;
    private static final int LIST_LIMIT = 64;

    public GameUiStatePayload(
            int phase,
            int round,
            long day,
            int speed,
            int participants,
            int placed,
            int survivors,
            boolean paused,
            boolean canControl,
            boolean aiCanDeclareWarOnPlayer,
            List<String> fields,
            List<String> ruleLines,
            String message) {
        this.phase = phase;
        this.round = round;
        this.day = day;
        this.speed = speed;
        this.participants = participants;
        this.placed = placed;
        this.survivors = survivors;
        this.paused = paused;
        this.canControl = canControl;
        this.aiCanDeclareWarOnPlayer = aiCanDeclareWarOnPlayer;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.ruleLines = ruleLines == null ? List.of() : List.copyOf(ruleLines);
        this.message = message == null ? "" : message;
    }

    /**
     * 界面里可编辑的十个字段，按界面行顺序（口径来自 {@link GameRules#UI_FIELDS}），
     * 末尾再带上普通设置的默认游戏模式与自然天灾当前值。
     */
    public static List<String> uiFields(GameRules rules, boolean autoDisasters) {
        List<String> fields = new java.util.ArrayList<>(GameRules.UI_FIELDS.stream()
                .map(field -> field.key + "|" + rules.display(field))
                .toList());
        fields.add(GameRules.Field.DEFAULT_GAME_MODE.key + "|"
                + rules.display(GameRules.Field.DEFAULT_GAME_MODE));
        fields.add(GameRules.Field.AUTO_DISASTERS.key + "|" + autoDisasters);
        return List.copyOf(fields);
    }

    private static void write(FriendlyByteBuf buf, GameUiStatePayload payload) {
        buf.writeVarInt(payload.phase());
        buf.writeVarInt(payload.round());
        buf.writeVarLong(payload.day());
        buf.writeVarInt(payload.speed());
        buf.writeVarInt(payload.participants());
        buf.writeVarInt(payload.placed());
        buf.writeVarInt(payload.survivors());
        buf.writeBoolean(payload.paused());
        buf.writeBoolean(payload.canControl());
        buf.writeBoolean(payload.aiCanDeclareWarOnPlayer());
        writeStringList(buf, payload.fields(), TEXT_LIMIT);
        writeStringList(buf, payload.ruleLines(), LINE_LIMIT);
        buf.writeUtf(payload.message, TEXT_LIMIT);
    }

    private static GameUiStatePayload read(FriendlyByteBuf buf) {
        int phase = buf.readVarInt();
        if (phase < PHASE_IDLE || phase > PHASE_ENDED) {
            throw new io.netty.handler.codec.DecoderException(
                    "worldbox 对局界面状态不合法: phase=" + phase);
        }
        int round = buf.readVarInt();
        long day = buf.readVarLong();
        int speed = buf.readVarInt();
        int participants = buf.readVarInt();
        int placed = buf.readVarInt();
        int survivors = buf.readVarInt();
        boolean paused = buf.readBoolean();
        boolean canControl = buf.readBoolean();
        boolean aiCanDeclareWarOnPlayer = buf.readBoolean();
        List<String> fields = readStringList(buf, TEXT_LIMIT);
        List<String> ruleLines = readStringList(buf, LINE_LIMIT);
        String message = buf.readUtf(TEXT_LIMIT);
        return new GameUiStatePayload(phase, round, day, speed, participants, placed, survivors,
                paused, canControl, aiCanDeclareWarOnPlayer, fields, ruleLines, message);
    }

    private static void writeStringList(FriendlyByteBuf buf, List<String> values, int limit) {
        buf.writeVarInt(values.size());
        for (String value : values) {
            buf.writeUtf(value, limit);
        }
    }

    private static List<String> readStringList(FriendlyByteBuf buf, int limit) {
        int count = buf.readVarInt();
        if (count < 0 || count > LIST_LIMIT) {
            throw new io.netty.handler.codec.DecoderException(
                    "worldbox 对局界面状态不合法: 列表长度 " + count);
        }
        List<String> values = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            values.add(buf.readUtf(limit));
        }
        return values;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
