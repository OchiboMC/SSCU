package dev.sscu;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SSCUMod implements ModInitializer {
    public static final String MOD_ID = "super_smash_crafters_ultimate";

    private static final double SYNC_RANGE_SQ = 64.0 * 64.0;
    private static final double SMASH_REACH = 3.9;

    private static final Map<UUID, Long> CHARGE_START_NS = new ConcurrentHashMap<>();

    @Override
    public void onInitialize() {
        VanillaSoundConfig.ensureLoaded();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            SSCUSoundCommand.register(dispatcher)
        );

        PayloadTypeRegistry.clientboundPlay().register(ImpactPayload.TYPE, ImpactPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(HitstopPayload.TYPE, HitstopPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(DeathEmitterPayload.TYPE, DeathEmitterPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ChargeActionPayload.TYPE, ChargeActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ChargeSyncPayload.TYPE, ChargeSyncPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ChargeActionPayload.TYPE, (payload, ctx) -> {
            ServerPlayer player = ctx.player();
            ctx.server().execute(() -> handleChargeAction(player, payload));
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
            CHARGE_START_NS.remove(handler.player.getUUID())
        );
    }

    private static void handleChargeAction(ServerPlayer player, ChargeActionPayload payload) {
        if (!(player.level() instanceof ServerLevel level)) return;
        UUID id = player.getUUID();

        switch (payload.action()) {
            case ChargeActionPayload.ACTION_START -> {
                if (!isHoldingSword(player) || player.isSpectator() || !player.onGround()) return;
                CHARGE_START_NS.put(id, System.nanoTime());
                broadcastChargeSync(level, player, ChargeSyncPayload.PHASE_CHARGING, 0.0f);
            }
            case ChargeActionPayload.ACTION_CANCEL -> {
                if (CHARGE_START_NS.remove(id) != null) {
                    broadcastChargeSync(level, player, ChargeSyncPayload.PHASE_IDLE, 0.0f);
                }
            }
            case ChargeActionPayload.ACTION_RELEASE -> {
                Long startNs = CHARGE_START_NS.remove(id);
                if (startNs == null || !isHoldingSword(player) || player.isSpectator()) {
                    broadcastChargeSync(level, player, ChargeSyncPayload.PHASE_IDLE, 0.0f);
                    return;
                }

                double serverElapsed = (System.nanoTime() - startNs) * 1e-9;
                double maxAllowedRatio = ChargeMath.chargeRatio(serverElapsed + 0.08);
                double clientRatio = Float.isFinite(payload.chargeRatio())
                    ? Math.clamp(payload.chargeRatio(), 0.0, 1.0)
                    : maxAllowedRatio;
                double ratio = Math.min(clientRatio, maxAllowedRatio);

                executeSmashRelease(level, player, ratio);
            }
            default -> {}
        }
    }

    private static void executeSmashRelease(ServerLevel level, ServerPlayer player, double ratio) {
        float multiplier = (float) ChargeMath.damageMultiplierFromRatio(ratio);
        broadcastChargeSync(level, player, ChargeSyncPayload.PHASE_SWINGING, (float) ratio);

        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);

        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.0f, 1.0f);

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 slashCenter = eye.add(look.scale(1.8));
        level.sendParticles(ParticleTypes.SWEEP_ATTACK, slashCenter.x, slashCenter.y, slashCenter.z, 1, 0.0, 0.0, 0.0, 0.0);

        AABB searchBox = player.getBoundingBox().expandTowards(look.scale(SMASH_REACH)).inflate(1.3);
        List<LivingEntity> targets = level.getEntitiesOfClass(LivingEntity.class, searchBox, e ->
            e != player && e.isAlive() && !e.isSpectator()
                && e.getBoundingBox().getCenter().distanceTo(eye) <= SMASH_REACH + 0.5
        );

        targets.sort(Comparator.comparingDouble(e -> {
            Vec3 to = e.getBoundingBox().getCenter().subtract(eye).normalize();
            return -look.dot(to);
        }));

        SmashDamageHolder holder = (SmashDamageHolder) player;
        int hitCount = 0;
        for (LivingEntity target : targets) {
            Vec3 toTarget = target.getBoundingBox().getCenter().subtract(eye);
            double dist = toTarget.length();
            if (dist > SMASH_REACH + 0.5) continue;
            if (dist > 1e-4 && look.dot(toTarget.scale(1.0 / dist)) < 0.35) continue;

            holder.sscu$beginSmash(multiplier);
            try {
                player.attack(target);
            } finally {
                holder.sscu$endSmash();
            }

            Vec3 push = new Vec3(look.x, 0.0, look.z);
            if (push.lengthSqr() > 1e-4) {
                push = push.normalize();
                double extraKb = 0.25 + 0.55 * ratio;
                target.push(push.x * extraKb, 0.12 + 0.18 * ratio, push.z * extraKb);
            }
            if (++hitCount >= 3) break;
        }

        if (hitCount > 0) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.PLAYERS, 1.0f, 1.0f);
        }
    }

    public static boolean isPerformingSmashAttack(Player player) {
        return player instanceof SmashDamageHolder holder && holder.sscu$isSmashing();
    }

    private static boolean isHoldingSword(ServerPlayer player) {
        return player.getMainHandItem().is(ItemTags.SWORDS);
    }

    private static void broadcastChargeSync(ServerLevel level, ServerPlayer source, byte phase, float ratio) {
        ChargeSyncPayload packet = new ChargeSyncPayload(source.getId(), phase, ratio);
        for (ServerPlayer viewer : level.players()) {
            if (viewer == source || viewer.distanceToSqr(source) <= SYNC_RANGE_SQ) {
                if (ServerPlayNetworking.canSend(viewer, ChargeSyncPayload.TYPE)) {
                    ServerPlayNetworking.send(viewer, packet);
                }
            }
        }
    }
}
