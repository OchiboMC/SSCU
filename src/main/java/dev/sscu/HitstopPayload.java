package dev.sscu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record HitstopPayload(int attackerId, int targetId, int durationTicks, int attackerDelayTicks) implements CustomPacketPayload {
    public static final Type<HitstopPayload> TYPE =
        new Type<>(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "hitstop"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HitstopPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeVarInt(p.attackerId);
            buf.writeVarInt(p.targetId);
            buf.writeVarInt(p.durationTicks);
            buf.writeVarInt(p.attackerDelayTicks);
        },
        buf -> new HitstopPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt())
    );

    @Override
    public Type<HitstopPayload> type() {
        return TYPE;
    }
}
