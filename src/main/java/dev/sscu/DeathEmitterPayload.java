package dev.sscu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

public record DeathEmitterPayload(
    double x, double y, double z,
    double originX, double originY, double originZ
) implements CustomPacketPayload {
    public static final Type<DeathEmitterPayload> TYPE =
        new Type<>(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "death_emitter"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DeathEmitterPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeDouble(p.x);
            buf.writeDouble(p.y);
            buf.writeDouble(p.z);
            buf.writeDouble(p.originX);
            buf.writeDouble(p.originY);
            buf.writeDouble(p.originZ);
        },
        buf -> new DeathEmitterPayload(
            buf.readDouble(), buf.readDouble(), buf.readDouble(),
            buf.readDouble(), buf.readDouble(), buf.readDouble()
        )
    );

    public DeathEmitterPayload(Vec3 position, Vec3 launchOrigin) {
        this(position.x, position.y, position.z, launchOrigin.x, launchOrigin.y, launchOrigin.z);
    }

    public Vec3 position() {
        return new Vec3(x, y, z);
    }

    public Vec3 launchOrigin() {
        return new Vec3(originX, originY, originZ);
    }

    @Override
    public Type<DeathEmitterPayload> type() {
        return TYPE;
    }
}
