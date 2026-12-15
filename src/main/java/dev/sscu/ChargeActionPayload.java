package dev.sscu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ChargeActionPayload(byte action, float chargeRatio) implements CustomPacketPayload {
    public static final byte ACTION_START = 0;
    public static final byte ACTION_RELEASE = 1;
    public static final byte ACTION_CANCEL = 2;

    public static final Type<ChargeActionPayload> TYPE =
        new Type<>(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "charge_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ChargeActionPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeByte(p.action);
            buf.writeFloat(p.chargeRatio);
        },
        buf -> new ChargeActionPayload(buf.readByte(), buf.readFloat())
    );

    @Override
    public Type<ChargeActionPayload> type() {
        return TYPE;
    }
}
