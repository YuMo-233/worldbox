package com.yumo233.worldbox.net;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 报名界面的操作意图。操作者身份由服务端连接提供。 */
public sealed interface TrialAction extends CustomPacketPayload {

    Type<TrialAction> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "trial_action"));
    StreamCodec<FriendlyByteBuf, TrialAction> STREAM_CODEC = StreamCodec.of(TrialAction::write, TrialAction::read);

    long roundId();

    record Start() implements TrialAction {
        @Override public long roundId() { return 0; }
    }

    record ChooseRole(long roundId, TrialView.Role role) implements TrialAction {}

    record MoveToSpectator(long roundId, UUID target) implements TrialAction {}

    record UpdateProfile(long roundId, String nationName, String capitalName, int flagColor) implements TrialAction {}

    record ChooseStart(long roundId, String startId) implements TrialAction {}

    record RequestSwap(long roundId, UUID target) implements TrialAction {}

    record SetReady(long roundId, boolean ready) implements TrialAction {}

    record Cancel(long roundId) implements TrialAction {}

    static TrialAction start() {
        return new Start();
    }

    static TrialAction chooseRole(long roundId, TrialView.Role role) {
        return new ChooseRole(roundId, role);
    }

    static TrialAction moveToSpectator(long roundId, UUID target) {
        return new MoveToSpectator(roundId, target);
    }

    static TrialAction updateProfile(long roundId, String nationName, String capitalName, int flagColor) {
        return new UpdateProfile(roundId, nationName, capitalName, flagColor);
    }

    static TrialAction chooseStart(long roundId, String startId) {
        return new ChooseStart(roundId, startId);
    }

    static TrialAction requestSwap(long roundId, UUID target) {
        return new RequestSwap(roundId, target);
    }

    static TrialAction setReady(long roundId, boolean ready) {
        return new SetReady(roundId, ready);
    }

    static TrialAction cancel(long roundId) {
        return new Cancel(roundId);
    }

    @Override
    default Type<TrialAction> type() {
        return TYPE;
    }

    private static void write(FriendlyByteBuf buf, TrialAction action) {
        Kind kind = switch (action) {
            case Start ignored -> Kind.START;
            case ChooseRole ignored -> Kind.CHOOSE_ROLE;
            case MoveToSpectator ignored -> Kind.MOVE_TO_SPECTATOR;
            case UpdateProfile ignored -> Kind.UPDATE_PROFILE;
            case ChooseStart ignored -> Kind.CHOOSE_START;
            case RequestSwap ignored -> Kind.REQUEST_SWAP;
            case SetReady ignored -> Kind.SET_READY;
            case Cancel ignored -> Kind.CANCEL;
        };
        buf.writeEnum(kind);
        if (kind == Kind.START) {
            return;
        }
        buf.writeVarLong(action.roundId());
        switch (action) {
            case Start ignored -> {}
            case Cancel ignored -> {}
            case ChooseRole choose -> buf.writeEnum(choose.role());
            case MoveToSpectator move -> buf.writeUUID(move.target());
            case UpdateProfile profile -> {
                buf.writeUtf(profile.nationName(), TrialView.NAME_LIMIT);
                buf.writeUtf(profile.capitalName(), TrialView.NAME_LIMIT);
                buf.writeInt(profile.flagColor());
            }
            case ChooseStart choose -> buf.writeUtf(choose.startId(), TrialView.START_ID_LIMIT);
            case RequestSwap swap -> buf.writeUUID(swap.target());
            case SetReady ready -> buf.writeBoolean(ready.ready());
        }
    }

    private static TrialAction read(FriendlyByteBuf buf) {
        Kind kind = readEnum(buf, Kind.class);
        if (kind == Kind.START) {
            return start();
        }
        long roundId = buf.readVarLong();
        if (roundId <= 0) {
            throw new DecoderException("试玩轮次无效：" + roundId);
        }
        return switch (kind) {
            case START -> throw new AssertionError(kind);
            case CHOOSE_ROLE -> chooseRole(roundId, readEnum(buf, TrialView.Role.class));
            case MOVE_TO_SPECTATOR -> moveToSpectator(roundId, buf.readUUID());
            case UPDATE_PROFILE -> updateProfile(roundId, buf.readUtf(TrialView.NAME_LIMIT),
                    buf.readUtf(TrialView.NAME_LIMIT), buf.readInt());
            case CHOOSE_START -> chooseStart(roundId, buf.readUtf(TrialView.START_ID_LIMIT));
            case REQUEST_SWAP -> requestSwap(roundId, buf.readUUID());
            case SET_READY -> setReady(roundId, buf.readBoolean());
            case CANCEL -> cancel(roundId);
        };
    }

    static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, Class<E> type) {
        int id = buf.readVarInt();
        E[] values = type.getEnumConstants();
        if (id < 0 || id >= values.length) {
            throw new DecoderException("试玩消息的 " + type.getSimpleName() + " 无效：" + id);
        }
        return values[id];
    }

    enum Kind { START, CHOOSE_ROLE, MOVE_TO_SPECTATOR, UPDATE_PROFILE, CHOOSE_START, REQUEST_SWAP, SET_READY, CANCEL }
}
