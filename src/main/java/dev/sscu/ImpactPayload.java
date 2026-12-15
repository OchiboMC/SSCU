package dev.sscu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public record ImpactPayload(
    int entityId,
    double x,
    double y,
    double z,
    List<VanillaSoundConfig.Entry> uiSounds
) implements CustomPacketPayload {
    public static final Type<ImpactPayload> TYPE =
        new Type<>(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "impact"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ImpactPayload> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeVarInt(p.entityId);
            buf.writeDouble(p.x);
            buf.writeDouble(p.y);
            buf.writeDouble(p.z);
            buf.writeVarInt(p.uiSounds.size());
            for (VanillaSoundConfig.Entry e : p.uiSounds) {
                buf.writeUtf(e.id());
                buf.writeFloat(e.volume());
                buf.writeFloat(e.pitch());
            }
        },
        buf -> {
            int entityId = buf.readVarInt();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            int count = buf.readVarInt();
            List<VanillaSoundConfig.Entry> sounds = new ArrayList<>(Math.max(0, Math.min(count, 64)));
            for (int i = 0; i < count; i++) {
                String id = buf.readUtf();
                float vol = buf.readFloat();
                float pitch = buf.readFloat();
                sounds.add(new VanillaSoundConfig.Entry(id, vol, pitch));
            }
            return new ImpactPayload(entityId, x, y, z, List.copyOf(sounds));
        }
    );

    public ImpactPayload(int entityId, Vec3 p, List<VanillaSoundConfig.Entry> uiSounds) {
        this(entityId, p.x, p.y, p.z, uiSounds);
    }

    public Vec3 position() {
        return new Vec3(x, y, z);
    }

    @Override
    public Type<ImpactPayload> type() {
        return TYPE;
    }
}
