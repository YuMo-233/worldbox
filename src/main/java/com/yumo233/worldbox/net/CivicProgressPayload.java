package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 一批只发给本国玩家的民生进展。 */
public record CivicProgressPayload(UUID gameId, int round, UUID viewerId, int polityId, List<Report> reports)
        implements CustomPacketPayload {

    static final int MAX_REPORTS = 12;
    private static final int MAX_TEXT = 384;

    public static final Type<CivicProgressPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "civic_progress"));
    public static final StreamCodec<FriendlyByteBuf, CivicProgressPayload> STREAM_CODEC =
            StreamCodec.of(CivicProgressPayload::write, CivicProgressPayload::read);

    public CivicProgressPayload {
        reports = List.copyOf(reports);
    }

    public record Report(int jobId, int revision, String text) {}

    @Override
    public Type<CivicProgressPayload> type() {
        return TYPE;
    }

    private static void write(FriendlyByteBuf buf, CivicProgressPayload payload) {
        buf.writeUUID(payload.gameId());
        buf.writeVarInt(payload.round());
        buf.writeUUID(payload.viewerId());
        buf.writeVarInt(payload.polityId());
        buf.writeVarInt(payload.reports().size());
        for (Report report : payload.reports()) {
            buf.writeVarInt(report.jobId());
            buf.writeVarInt(report.revision());
            String text = report.text();
            if (text.length() > MAX_TEXT) {
                int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
                text = text.substring(0, end);
            }
            buf.writeUtf(text, MAX_TEXT);
        }
    }

    private static CivicProgressPayload read(FriendlyByteBuf buf) {
        UUID gameId = buf.readUUID();
        int round = buf.readVarInt();
        UUID viewerId = buf.readUUID();
        int polityId = buf.readVarInt();
        int count = buf.readVarInt();
        if (round < 0 || polityId <= 0 || count < 1 || count > MAX_REPORTS) {
            throw new DecoderException("无效的民生进展范围");
        }
        List<Report> reports = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int jobId = buf.readVarInt();
            int revision = buf.readVarInt();
            String text = buf.readUtf(MAX_TEXT);
            if (jobId <= 0 || revision <= 0 || text.isBlank()) {
                throw new DecoderException("无效的民生进展条目");
            }
            reports.add(new Report(jobId, revision, text));
        }
        return new CivicProgressPayload(gameId, round, viewerId, polityId, reports);
    }
}
