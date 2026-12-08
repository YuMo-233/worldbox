package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 对局设置界面点出来的动作（客户端 → 服务端）。
 *
 * <p>一条包走所有按钮，靠 {@code action} 分派到 {@code GameSetupService}：
 * 改规则（rule，配 field + value）、开始对局（start）、下一局（next）、结束（end）、暂停（pause）、恢复（resume）。</p>
 *
 * <p>只发「意图」，不做任何校验：服务端在 {@code GameSetupService} 里判房主/上帝、判阶段、判规则区间，
 * 回执（成功/失败的中文文案）通过 {@link GameUiStatePayload} 里的 {@code message} 带回给发起人。</p>
 */
public record GameSetupActionPayload(String action, String field, String value) implements CustomPacketPayload {

    /** 单条字段上限，防恶意大包。 */
    private static final int ACTION_LIMIT = 16;
    private static final int FIELD_LIMIT = 32;
    private static final int VALUE_LIMIT = 64;

    public static final CustomPacketPayload.Type<GameSetupActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "game_setup_action"));

    public static final StreamCodec<FriendlyByteBuf, GameSetupActionPayload> STREAM_CODEC =
            StreamCodec.of(GameSetupActionPayload::write, GameSetupActionPayload::read);

    /** 改规则：action="rule"，field=字段键，value=原始值。 */
    public static final String ACTION_RULE = "rule";
    public static final String ACTION_START = "start";
    public static final String ACTION_NEXT = "next";
    public static final String ACTION_END = "end";
    public static final String ACTION_PAUSE = "pause";
    public static final String ACTION_RESUME = "resume";

    public GameSetupActionPayload(String action, String field, String value) {
        this.action = action == null ? "" : action;
        this.field = field == null ? "" : field;
        this.value = value == null ? "" : value;
    }

    /** 改规则的便捷构造。 */
    public static GameSetupActionPayload ofRule(String field, String value) {
        return new GameSetupActionPayload(ACTION_RULE, field, value);
    }

    private static void write(FriendlyByteBuf buf, GameSetupActionPayload payload) {
        buf.writeUtf(payload.action, ACTION_LIMIT);
        buf.writeUtf(payload.field, FIELD_LIMIT);
        buf.writeUtf(payload.value, VALUE_LIMIT);
    }

    private static GameSetupActionPayload read(FriendlyByteBuf buf) {
        String action = buf.readUtf(ACTION_LIMIT);
        String field = buf.readUtf(FIELD_LIMIT);
        String value = buf.readUtf(VALUE_LIMIT);
        if (action.isBlank()) {
            throw new io.netty.handler.codec.DecoderException("worldbox 对局动作不合法：action 不能为空");
        }
        if (ACTION_RULE.equals(action) && field.isBlank()) {
            throw new io.netty.handler.codec.DecoderException("worldbox 改规则动作不带字段名");
        }
        return new GameSetupActionPayload(action, field, value);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
