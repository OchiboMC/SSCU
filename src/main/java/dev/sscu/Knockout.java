package dev.sscu;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Holds the defeated mob for the 1s hitstop, then launches it along the knockout arc. */
public final class Knockout {
    private static final DustParticleOptions WHITE = new DustParticleOptions(0xf5faff, 1.0f);
    private static final DustParticleOptions ICE = new DustParticleOptions(0xa9e6ff, 1.15f);

    private final Vec3 origin;
    private final Vec3 direction;
    private final double centerHeight;
    private Vec3 last;
    private int tick;
    private boolean finished;

    public Knockout(LivingEntity mob, ServerPlayer attacker) {
        origin = last = mob.position();
        centerHeight = Math.clamp(mob.getBbHeight() * 0.6, 0.3, 2.2);
        Vec3 away = origin.subtract(attacker.position()).multiply(1, 0, 1);
        if (away.lengthSqr() < 1e-6) away = attacker.getLookAngle().multiply(1, 0, 1);
        direction = away.lengthSqr() < 1e-6 ? new Vec3(0, 0, 1) : away.normalize();

        mob.stopRiding();
        mob.setNoGravity(true);
        mob.setRequiresPrecisePosition(true);
        mob.setDeltaMovement(Vec3.ZERO);
        mob.deathTime = 0;
    }

    public boolean isHolding() {
        return tick <= Flight.HOLD_TICKS;
    }

    public void tick(ServerLevel level, LivingEntity mob) {
        mob.setDeltaMovement(Vec3.ZERO);
        if (finished) return;

        int f = ++tick - Flight.HOLD_TICKS;
        if (f <= 0) {
            mob.setPos(origin);
            mob.deathTime = 0;
            return;
        }

        Flight.Offset offset = Flight.offset(f);
        Vec3 next = origin.add(direction.scale(offset.horizontal())).add(0, offset.rise(), 0);
        if (!inLoadedArea(level, next) || !inLoadedArea(level, last.lerp(next, 0.5))) {
            finish(level, center(last));
            return;
        }

        mob.setPos(next);
        mob.setYRot(mob.getYRot() + 28.0f);
        if (f == 1) {
            VanillaSoundConfig.play(VanillaSoundConfig.Group.LAUNCH, level, origin);
        }
        for (int i = 1; i <= 3; ++i) {
            Vec3 p = center(last.lerp(next, i / 3.0));
            if (i == 3) particles(level, WHITE, p, 2, 0.15, 0.02);
            if (f <= 11) particles(level, ParticleTypes.CLOUD, p, 3, 0.28, 0.025);
        }
        last = next;
        if (f >= Flight.FLIGHT_TICKS) {
            finish(level, center(last));
        }
    }

    private Vec3 center(Vec3 at) {
        return at.add(0, centerHeight, 0);
    }

    private static boolean inLoadedArea(ServerLevel level, Vec3 at) {
        BlockPos p = BlockPos.containing(at);
        return level.hasChunkAt(p) && level.isPositionEntityTicking(p) && level.getWorldBorder().isWithinBounds(p);
    }

    private void finish(ServerLevel level, Vec3 at) {
        finished = true;
        Vec3 axis = direction.add(0, 0.42, 0).normalize();
        Vec3 across = new Vec3(-direction.z, 0, direction.x);
        for (int i = -5; i <= 10; i++) {
            Vec3 p = at.add(axis.scale(i * 1.25));
            particles(level, WHITE, p, 4, 0.18, 0.035);
            if ((i & 1) == 0 && Math.abs(i) <= 7) {
                particles(level, ICE, p.add(across.scale(0.65)), 3, 0.22, 0.045);
                particles(level, ICE, p.subtract(across.scale(0.65)), 3, 0.22, 0.045);
            }
        }
        particles(level, ParticleTypes.END_ROD, at, 16, 0.4, 0.20);
        particles(level, ParticleTypes.CLOUD, at, 10, 0.6, 0.075);
        DeathEmitterPayload emitter = new DeathEmitterPayload(at, center(origin));
        double rangeSq = 256.0 * 256.0;
        for (ServerPlayer viewer : level.players()) {
            if (viewer.distanceToSqr(at) <= rangeSq || viewer.distanceToSqr(origin) <= rangeSq) {
                if (ServerPlayNetworking.canSend(viewer, DeathEmitterPayload.TYPE)) {
                    ServerPlayNetworking.send(viewer, emitter);
                }
            }
        }
        VanillaSoundConfig.play(VanillaSoundConfig.Group.BURST, level, at);
    }

    private static void particles(ServerLevel level, ParticleOptions type, Vec3 p, int count, double spread, double speed) {
        level.sendParticles(type, true, false, p.x, p.y, p.z, count, spread, spread, spread, speed);
    }
}
