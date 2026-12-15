package dev.sscu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ChargeSyncPayload(int playerId, byte phase, float chargeRatio) implements CustomPacketPayload {
    public static final byte PHASE_IDLE = 0;
    public static final byte PHASE_CHARGING = 1;
    public static final byte PHASE_SWINGING = 2;

    public static final Type<ChargeSyncPayload> TYPE =
        new Type<>(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "charge_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChargeSyncPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeVarInt(p.playerId);
            buf.writeByte(p.phase);
            buf.writeFloat(p.chargeRatio);
        },
        buf -> new ChargeSyncPayload(buf.readVarInt(), buf.readByte(), buf.readFloat())
    );

    @Override
    public Type<ChargeSyncPayload> type() {
        return TYPE;
    }
}
