package dev.sscu.client;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.sscu.DeathEmitterPayload;
import dev.sscu.Flight;
import dev.sscu.HitstopPayload;
import dev.sscu.ImpactPayload;
import dev.sscu.SSCUMod;
import dev.sscu.VanillaSoundConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ThreadLocalRandom;

public final class SSCUClient implements ClientModInitializer {
    public static final double DURATION_SECONDS = 1.0;
    public static final double CAMERA_TRANSITION_SECONDS = 0.2;
    public static final double CAMERA_RETURN_SECONDS = 0.2;
    private static final double CAMERA_TOTAL_SECONDS = DURATION_SECONDS + CAMERA_RETURN_SECONDS;
    private static final double CAMERA_ZOOM_AMOUNT = 0.24;
    private static final double FAR_CAMERA_THRESHOLD = 7.0;
    private static final double PLAYER_DITHER_NEAR = 0.55;
    private static final double PLAYER_DITHER_FAR = 1.65;
    public static final int SLOW_DIVISOR = 10; // 0.1x slow-motion
    private static final int UBO_SIZE = 32;
    private static final int DITHER_UBO_SIZE = 16;
    private static final Vector4f CLEAR_TRANSPARENT = new Vector4f(0.0f, 0.0f, 0.0f, 0.0f);
    private static final int DEATH_EMITTER_TICKS = 30; // 1.5 seconds
    private static final int DEATH_EMITTER_PARTICLES_PER_TICK = 90;
    private static final double DEATH_EMITTER_RADIUS = 3.0;

    public record CameraShot(Vec3 pos, float yaw, float pitch, boolean detached) {}

    private static final RenderPipeline IMPACT_PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "pipeline/impact"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "core/impact"))
        .withBindGroupLayout(BindGroupLayout.builder()
            .withUniform("ImpactUniforms", UniformType.UNIFORM_BUFFER)
            .build())
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withColorTargetState(ColorTargetState.DEFAULT)
        .withCull(false)
        .build();

    private static final RenderPipeline PLAYER_DITHER_PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "pipeline/player_dither"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(Identifier.fromNamespaceAndPath(SSCUMod.MOD_ID, "core/player_dither"))
        .withBindGroupLayout(BindGroupLayout.builder()
            .withUniform("PlayerSampler", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("DitherUniforms", UniformType.UNIFORM_BUFFER)
            .build())
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withColorTargetState(ColorTargetState.DEFAULT)
        .withCull(false)
        .build();

    private static final class EntityHitstop {
        long endNs;
        boolean keepRed;
        int delayTicks;
        int subTick;

        EntityHitstop(long endNs, boolean keepRed, int delayTicks) {
            this.endNs = endNs;
            this.keepRed = keepRed;
            this.delayTicks = delayTicks;
            this.subTick = -1;
        }
    }

    private static final class DeathEmitter {
        final Vec3 center;
        final Vec3 direction;
        final Vec3 basisU;
        final Vec3 basisV;
        int remainingTicks;

        DeathEmitter(Vec3 center, Vec3 launchOrigin) {
            this.center = center;
            Vec3 toOrigin = launchOrigin.subtract(center);
            this.direction = toOrigin.lengthSqr() < 1e-6 ? new Vec3(0.0, 0.0, 1.0) : toOrigin.normalize();
            Vec3 upRef = Math.abs(this.direction.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(1.0, 0.0, 0.0);
            this.basisU = this.direction.cross(upRef).normalize();
            this.basisV = this.direction.cross(this.basisU).normalize();
            this.remainingTicks = DEATH_EMITTER_TICKS;
        }
    }

    private static SSCUClient instance;
    private long startedNs;
    private Object world;
    private int targetEntityId = -1;
    private Vec3 targetWorldCenter;
    private Vec3 startCamPos;
    private float startCamYaw;
    private float startCamPitch;
    private Vec3 goalCamPos;
    private float goalCamYaw;
    private float goalCamPitch;
    private double goalZoomAmount = CAMERA_ZOOM_AMOUNT;
    private float centerX = 0.5f;
    private float centerY = 0.5f;
    private GpuBuffer uniformBuffer;
    private GpuBuffer ditherUniformBuffer;
    private TextureTarget playerDitherTarget;
    private final Map<Integer, EntityHitstop> hitstopEntities = new HashMap<>();
    private final List<DeathEmitter> deathEmitters = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        instance = this;
        ClientPlayNetworking.registerGlobalReceiver(
            ImpactPayload.TYPE,
            (payload, ctx) -> ctx.client().execute(() -> acceptImpact(payload, ctx.client()))
        );
        ClientPlayNetworking.registerGlobalReceiver(
            HitstopPayload.TYPE,
            (payload, ctx) -> ctx.client().execute(() -> acceptHitstop(payload, ctx.client()))
        );
        ClientPlayNetworking.registerGlobalReceiver(
            DeathEmitterPayload.TYPE,
            (payload, ctx) -> ctx.client().execute(() -> acceptDeathEmitter(payload, ctx.client()))
        );
        ClientTickEvents.START_CLIENT_TICK.register(this::onClientTickStart);
        ChargeClient.init();
    }

    private void onClientTickStart(Minecraft mc) {
        if (mc.level == null || world != mc.level) {
            hitstopEntities.clear();
            deathEmitters.clear();
            startedNs = 0;
            targetEntityId = -1;
            return;
        }
        tickDeathEmitters(mc);
        long now = System.nanoTime();
        Iterator<Map.Entry<Integer, EntityHitstop>> it = hitstopEntities.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, EntityHitstop> entry = it.next();
            EntityHitstop state = entry.getValue();
            if (now >= state.endNs) {
                it.remove();
                continue;
            }
            if (state.delayTicks > 0) {
                state.delayTicks--;
                continue;
            }
            state.subTick = (state.subTick + 1) % SLOW_DIVISOR;
            if (state.keepRed) {
                Entity entity = mc.level.getEntity(entry.getKey());
                if (entity instanceof LivingEntity living) {
                    living.hurtTime = 10;
                    living.deathTime = 0;
                }
            }
        }
    }

    private void acceptDeathEmitter(DeathEmitterPayload payload, Minecraft mc) {
        if (mc.level == null) return;
        if (world != mc.level) {
            world = mc.level;
            hitstopEntities.clear();
            deathEmitters.clear();
        }
        Vec3 pos = payload.position();
        Vec3 origin = payload.launchOrigin();
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)
            || !Double.isFinite(origin.x) || !Double.isFinite(origin.y) || !Double.isFinite(origin.z)) {
            return;
        }
        deathEmitters.add(new DeathEmitter(pos, origin));
    }

    private void tickDeathEmitters(Minecraft mc) {
        if (deathEmitters.isEmpty() || mc.particleEngine == null) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Iterator<DeathEmitter> it = deathEmitters.iterator();
        while (it.hasNext()) {
            DeathEmitter emitter = it.next();
            for (int i = 0; i < DEATH_EMITTER_PARTICLES_PER_TICK; i++) {
                double rNorm = Math.sqrt(rng.nextDouble());
                double theta = rng.nextDouble() * (Math.PI * 2.0);
                double rDist = rNorm * DEATH_EMITTER_RADIUS;
                Vec3 offset = emitter.basisU.scale(Math.cos(theta) * rDist)
                    .add(emitter.basisV.scale(Math.sin(theta) * rDist));
                Vec3 spawnPos = emitter.center.add(offset);

                double speedT = Flight.sampleCenterBiased(rng.nextDouble(), rNorm);
                double speedPerTick = 1.0 + 7.0 * speedT;

                double scaleT = Flight.sampleCenterBiased(rng.nextDouble(), rNorm);
                float scale = (float) (3.0 + 1.5 * scaleT);

                Particle p = mc.particleEngine.createParticle(
                    new DustParticleOptions(0xFFFFFF, 1.0f),
                    spawnPos.x, spawnPos.y, spawnPos.z,
                    0.0, 0.0, 0.0
                );
                if (p != null) {
                    p.scale(scale);
                    p.setParticleSpeed(
                        emitter.direction.x * speedPerTick,
                        emitter.direction.y * speedPerTick,
                        emitter.direction.z * speedPerTick
                    );
                }
            }
            if (--emitter.remainingTicks <= 0) {
                it.remove();
            }
        }
    }

    private void acceptHitstop(HitstopPayload payload, Minecraft mc) {
        if (mc.level == null || payload.durationTicks() <= 0) return;
        if (world != mc.level) {
            world = mc.level;
            hitstopEntities.clear();
        }
        long endNs = System.nanoTime() + payload.durationTicks() * 50_000_000L;
        int attackerDelay = Math.max(0, payload.attackerDelayTicks());
        registerHitstopEntity(payload.attackerId(), endNs, false, attackerDelay);
        registerHitstopEntity(payload.targetId(), endNs, true, 0);

        Entity target = mc.level.getEntity(payload.targetId());
        if (target instanceof LivingEntity living) {
            living.hurtTime = 10;
            living.deathTime = 0;
        }
    }

    private void registerHitstopEntity(int entityId, long endNs, boolean keepRed, int delayTicks) {
        if (entityId < 0) return;
        EntityHitstop existing = hitstopEntities.get(entityId);
        if (existing != null) {
            existing.endNs = Math.max(existing.endNs, endNs);
            existing.keepRed |= keepRed;
            existing.delayTicks = Math.min(existing.delayTicks, delayTicks);
        } else {
            hitstopEntities.put(entityId, new EntityHitstop(endNs, keepRed, delayTicks));
        }
    }

    private void acceptImpact(ImpactPayload payload, Minecraft mc) {
        if (mc.level == null
            || !Double.isFinite(payload.x())
            || !Double.isFinite(payload.y())
            || !Double.isFinite(payload.z())) {
            return;
        }
        if (world != mc.level) {
            world = mc.level;
            hitstopEntities.clear();
        }
        targetEntityId = payload.entityId();
        targetWorldCenter = payload.position();
        centerX = 0.5f;
        centerY = 0.5f;

        setupCinematicCamera(mc);
        updateProjectedCenter(mc.gameRenderer.mainCamera());
        startedNs = System.nanoTime();

        Entity target = mc.level.getEntity(targetEntityId);
        if (target instanceof LivingEntity living) {
            living.hurtTime = 10;
            living.deathTime = 0;
        }

        // Play impact sound directly as non-attenuated UI sound for the attacking player
        for (VanillaSoundConfig.Entry entry : payload.uiSounds()) {
            SoundEvent sound = entry.resolve();
            if (sound != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, entry.pitch(), entry.volume()));
            }
        }
    }

    private void setupCinematicCamera(Minecraft mc) {
        Camera cam = mc.gameRenderer.mainCamera();
        startCamPos = cam.position();
        startCamYaw = cam.yRot();
        startCamPitch = cam.xRot();

        Vec3 playerEye = mc.player != null ? mc.player.getEyePosition() : startCamPos;
        Vec3 playerCenter = mc.player != null ? mc.player.getBoundingBox().getCenter() : playerEye;
        double pairDist = playerCenter.distanceTo(targetWorldCenter);
        boolean farMode = pairDist >= FAR_CAMERA_THRESHOLD;

        Vec3 toTarget = targetWorldCenter.subtract(playerEye);
        Vec3 forward = new Vec3(toTarget.x, 0.0, toTarget.z);
        if (forward.lengthSqr() < 1e-4 && mc.player != null) {
            forward = mc.player.getLookAngle().multiply(1.0, 0.0, 1.0);
        }
        forward = forward.lengthSqr() < 1e-4 ? new Vec3(0.0, 0.0, 1.0) : forward.normalize();
        Vec3 right = new Vec3(-forward.z, 0.0, forward.x);

        Vec3 lookTarget;
        double baseDist;
        if (farMode) {
            lookTarget = targetWorldCenter;
            baseDist = 2.65;
            Entity targetEntity = (mc.level != null && targetEntityId >= 0) ? mc.level.getEntity(targetEntityId) : null;
            goalZoomAmount = computeFarHitboxZoomAmount(targetEntity);
        } else {
            lookTarget = targetWorldCenter.lerp(playerCenter, 0.22);
            baseDist = Math.clamp(2.35 + pairDist * 0.35, 2.55, 4.35);
            goalZoomAmount = Math.clamp(CAMERA_ZOOM_AMOUNT - Math.max(0.0, pairDist - 2.5) * 0.035, 0.08, CAMERA_ZOOM_AMOUNT);
        }

        goalCamPos = chooseSafeCameraPos(mc, playerEye, playerCenter, lookTarget, forward, right, baseDist, !farMode);

        Vec3 look = lookTarget.subtract(goalCamPos);
        if (look.lengthSqr() < 1e-6) {
            goalCamYaw = startCamYaw;
            goalCamPitch = startCamPitch;
        } else {
            goalCamYaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
            goalCamPitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
        }
    }

    private static double computeFarHitboxZoomAmount(Entity target) {
        double boxSize = 1.8;
        if (target != null) {
            AABB box = target.getBoundingBox();
            boxSize = Math.max(box.getYsize(), Math.max(box.getXsize(), box.getZsize()));
        }
        double sizeT = Math.clamp((boxSize - 0.5) / 3.3, 0.0, 1.0);
        double fovMult = 0.50 + 0.50 * sizeT;
        return 1.0 - fovMult;
    }

    private Vec3 chooseSafeCameraPos(
        Minecraft mc,
        Vec3 playerEye,
        Vec3 playerCenter,
        Vec3 lookTarget,
        Vec3 forward,
        Vec3 right,
        double baseDist,
        boolean frameBoth
    ) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double firstSide = rng.nextBoolean() ? 1.0 : -1.0;

        Vec3 bestPos = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < 16; i++) {
            double sideSign = (i % 2 == 0) ? firstSide : -firstSide;
            double angleRad = Math.toRadians(38.0 + rng.nextDouble() * 34.0);
            double dist = baseDist + rng.nextDouble() * 0.45;
            double upOffset = 0.25 + rng.nextDouble() * 0.60;

            Vec3 horiz = right.scale(sideSign * Math.sin(angleRad))
                .subtract(forward.scale(Math.cos(angleRad)));
            Vec3 desired = playerEye.add(horiz.scale(dist)).add(0.0, upOffset, 0.0);

            Vec3 candidate = desired;
            boolean pathClear = true;
            boolean targetClear = true;
            boolean free = true;

            if (mc.level != null && mc.player != null) {
                BlockHitResult hit = mc.level.clip(new ClipContext(
                    playerEye, desired, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player
                ));
                if (hit.getType() != HitResult.Type.MISS) {
                    pathClear = false;
                    Vec3 ray = desired.subtract(playerEye);
                    double rayLen = ray.length();
                    if (rayLen > 1e-4) {
                        double hitDist = hit.getLocation().distanceTo(playerEye);
                        double safeDist = Math.max(0.35, hitDist - 0.28);
                        candidate = playerEye.add(ray.scale(safeDist / rayLen));
                    } else {
                        candidate = playerEye;
                    }
                }

                free = isCameraSpaceFree(mc, candidate);
                if (!free) {
                    for (int step = 1; step <= 6; step++) {
                        Vec3 pulled = candidate.lerp(playerEye, step / 6.0);
                        if (isCameraSpaceFree(mc, pulled)) {
                            candidate = pulled;
                            free = true;
                            break;
                        }
                    }
                }

                BlockHitResult targetHit = mc.level.clip(new ClipContext(
                    targetWorldCenter, candidate, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player
                ));
                targetClear = targetHit.getType() == HitResult.Type.MISS;
            }

            double actualDist = candidate.distanceTo(playerEye);
            double framingBonus = 0.0;
            if (frameBoth) {
                Vec3 toLook = lookTarget.subtract(candidate);
                Vec3 toPlayer = playerCenter.subtract(candidate);
                Vec3 toMob = targetWorldCenter.subtract(candidate);
                if (toLook.lengthSqr() > 1e-4 && toPlayer.lengthSqr() > 1e-4 && toMob.lengthSqr() > 1e-4) {
                    Vec3 nLook = toLook.normalize();
                    Vec3 nPlayer = toPlayer.normalize();
                    Vec3 nMob = toMob.normalize();
                    double playerInFrame = nLook.dot(nPlayer);
                    double separation = 1.0 - nPlayer.dot(nMob);
                    if (playerInFrame > 0.78) framingBonus += 6.0;
                    if (separation > 0.04) framingBonus += 3.0;
                }
            }

            double score = actualDist
                + (free ? 100.0 : 0.0)
                + (pathClear ? 20.0 : 0.0)
                + (targetClear ? 5.0 : 0.0)
                + framingBonus
                + rng.nextDouble() * 0.9;

            if (score > bestScore) {
                bestScore = score;
                bestPos = candidate;
            }
        }

        return bestPos != null ? bestPos : playerEye.subtract(forward.scale(1.85)).add(right.scale(2.05)).add(0.0, 0.55, 0.0);
    }

    private static boolean isCameraSpaceFree(Minecraft mc, Vec3 pos) {
        return mc.level == null || mc.level.noCollision(null, AABB.ofSize(pos, 0.44, 0.44, 0.44));
    }

    public static CameraShot cinematicCamera(Camera camera, float partialTick) {
        CameraShot finisher = finisherCamera(camera);
        if (finisher != null) {
            return finisher;
        }
        return ChargeClient.cinematicCamera(camera, partialTick);
    }

    private static CameraShot finisherCamera(Camera camera) {
        SSCUClient client = instance;
        if (client == null || client.startedNs == 0 || client.startCamPos == null || client.goalCamPos == null) {
            return null;
        }
        if (camera == null || camera.isPanoramicMode()) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || client.world != mc.level) return null;
        double elapsed = (System.nanoTime() - client.startedNs) * 1e-9;
        if (elapsed < 0.0 || elapsed >= CAMERA_TOTAL_SECONDS) return null;

        if (elapsed < DURATION_SECONDS) {
            double t = Math.clamp(elapsed / CAMERA_TRANSITION_SECONDS, 0.0, 1.0);
            double ease = 1.0 - Math.pow(1.0 - t, 3.0);

            Vec3 pos = client.startCamPos.lerp(client.goalCamPos, ease);
            double yawDelta = Math.IEEEremainder(client.goalCamYaw - client.startCamYaw, 360.0);
            float yaw = (float) (client.startCamYaw + yawDelta * ease);
            float pitch = (float) (client.startCamPitch + (client.goalCamPitch - client.startCamPitch) * ease);
            return new CameraShot(pos, yaw, pitch, true);
        }

        double rt = Math.clamp((elapsed - DURATION_SECONDS) / CAMERA_RETURN_SECONDS, 0.0, 1.0);
        double ease = rt * rt * (3.0 - 2.0 * rt);

        Vec3 targetPos = camera.position();
        float targetYaw = camera.yRot();
        float targetPitch = camera.xRot();

        Vec3 pos = client.goalCamPos.lerp(targetPos, ease);
        double yawDelta = Math.IEEEremainder(targetYaw - client.goalCamYaw, 360.0);
        float yaw = (float) (client.goalCamYaw + yawDelta * ease);
        float pitch = (float) (client.goalCamPitch + (targetPitch - client.goalCamPitch) * ease);

        boolean keepDetached = camera.isDetached()
            || (mc.player != null && pos.distanceTo(mc.player.getEyePosition()) > PLAYER_DITHER_NEAR);
        return new CameraShot(pos, yaw, pitch, keepDetached);
    }

    public static float fovMultiplier() {
        SSCUClient client = instance;
        if (client == null || client.startedNs == 0) return 1.0f;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || client.world != mc.level) return 1.0f;
        double elapsed = (System.nanoTime() - client.startedNs) * 1e-9;
        if (elapsed < 0.0 || elapsed >= CAMERA_TOTAL_SECONDS) return 1.0f;

        if (elapsed < DURATION_SECONDS) {
            double t = Math.clamp(elapsed / CAMERA_TRANSITION_SECONDS, 0.0, 1.0);
            double ease = 1.0 - Math.pow(1.0 - t, 3.0);
            return (float) (1.0 - client.goalZoomAmount * ease);
        }

        double rt = Math.clamp((elapsed - DURATION_SECONDS) / CAMERA_RETURN_SECONDS, 0.0, 1.0);
        double ease = rt * rt * (3.0 - 2.0 * rt);
        return (float) (1.0 - client.goalZoomAmount * (1.0 - ease));
    }

    public static boolean shouldHideFirstPersonHand(Camera camera) {
        if (isActive() || ChargeClient.shouldHideFirstPersonHand(camera)) return true;
        SSCUClient client = instance;
        if (client == null || client.startedNs == 0) return false;
        double elapsed = (System.nanoTime() - client.startedNs) * 1e-9;
        return elapsed >= 0.0 && elapsed < CAMERA_TOTAL_SECONDS && camera != null && camera.isDetached();
    }

    public static void renderAfterLevel(GameRenderer renderer) {
        SSCUClient client = instance;
        if (client != null) {
            client.render(renderer);
        }
    }

    public static boolean isActive() {
        SSCUClient client = instance;
        if (client == null || client.startedNs == 0) return false;
        double elapsed = (System.nanoTime() - client.startedNs) * 1e-9;
        return elapsed >= 0.0 && elapsed < DURATION_SECONDS;
    }

    public static boolean isFinishCameraActive() {
        SSCUClient client = instance;
        if (client == null || client.startedNs == 0) return false;
        double elapsed = (System.nanoTime() - client.startedNs) * 1e-9;
        return elapsed >= 0.0 && elapsed < CAMERA_TOTAL_SECONDS;
    }

    public static boolean isEntityHitstopped(int entityId) {
        SSCUClient client = instance;
        if (client == null) return false;
        EntityHitstop state = client.hitstopEntities.get(entityId);
        return state != null && state.delayTicks == 0 && System.nanoTime() < state.endNs;
    }

    public static boolean shouldKeepRed(int entityId) {
        SSCUClient client = instance;
        if (client == null) return false;
        EntityHitstop state = client.hitstopEntities.get(entityId);
        return state != null && state.keepRed && System.nanoTime() < state.endNs;
    }

    public static boolean shouldStepEntity(int entityId) {
        SSCUClient client = instance;
        if (client == null) return true;
        EntityHitstop state = client.hitstopEntities.get(entityId);
        if (state == null || state.delayTicks > 0 || System.nanoTime() >= state.endNs) return true;
        return state.subTick == 0;
    }

    public static float slowPartialTick(int entityId, float partialTick) {
        SSCUClient client = instance;
        if (client == null) return partialTick;
        EntityHitstop state = client.hitstopEntities.get(entityId);
        if (state == null || state.delayTicks > 0 || System.nanoTime() >= state.endNs) return partialTick;
        int effectiveSub = Math.max(0, state.subTick);
        return Math.clamp((effectiveSub + partialTick) / (float) SLOW_DIVISOR, 0.0f, 1.0f);
    }

    private void render(GameRenderer renderer) {
        if (startedNs == 0) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || world != mc.level) {
            startedNs = 0;
            targetEntityId = -1;
            return;
        }

        double elapsed = (System.nanoTime() - startedNs) * 1e-9;
        if (elapsed < 0.0 || elapsed >= DURATION_SECONDS) {
            if (elapsed < 0.0 || elapsed >= CAMERA_TOTAL_SECONDS) {
                startedNs = 0;
                targetEntityId = -1;
            }
            return;
        }

        if (mc.gui.screen() != null || mc.gui.hud.isHidden()) return;

        RenderTarget mainTarget = renderer.mainRenderTarget();
        int width = mainTarget.width;
        int height = mainTarget.height;
        if (width <= 0 || height <= 0) return;

        updateProjectedCenter(renderer.mainCamera());

        if (uniformBuffer == null || uniformBuffer.isClosed()) {
            uniformBuffer = RenderSystem.getDevice().createBuffer(
                () -> SSCUMod.MOD_ID + ":impact_uniforms",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                UBO_SIZE
            );
        }

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, UBO_SIZE)
                .putVec2((float) width, (float) height)
                .putVec2(centerX, centerY)
                .putFloat((float) elapsed)
                .get();
            encoder.writeToBuffer(uniformBuffer.slice(), data);
        }

        try (RenderPass pass = encoder.createRenderPass(
            () -> SSCUMod.MOD_ID + ":impact",
            mainTarget.getColorTextureView(),
            Optional.empty()
        )) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(IMPACT_PIPELINE));
            pass.setUniform("ImpactUniforms", uniformBuffer);
            pass.draw(3, 1, 0, 0);
        }

        renderForegroundEntities(mc, renderer, mainTarget, encoder);
    }

    private void renderForegroundEntities(
        Minecraft mc,
        GameRenderer renderer,
        RenderTarget mainTarget,
        CommandEncoder encoder
    ) {
        if (mc.level == null) return;
        CameraRenderState camState = renderer.gameRenderState().levelRenderState.cameraRenderState;
        float partialTick = renderer.gameRenderState().levelRenderState.worldPartialTicks;
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        dispatcher.prepare(renderer.mainCamera(), null);
        Vec3 camPos = camState.pos;

        float playerOpacity = 0.0f;
        if (mc.player != null) {
            double playerDist = camPos.distanceTo(mc.player.getBoundingBox().getCenter());
            double t = Math.clamp((playerDist - PLAYER_DITHER_NEAR) / (PLAYER_DITHER_FAR - PLAYER_DITHER_NEAR), 0.0, 1.0);
            playerOpacity = (float) (t * t * (3.0 - 2.0 * t));
        }

        SubmitNodeStorage storage = new SubmitNodeStorage();
        storage.setUseImprovedTransparency(false);
        PoseStack poseStack = new PoseStack();
        boolean submitted = false;

        if (targetEntityId >= 0) {
            Entity target = mc.level.getEntity(targetEntityId);
            if (target != null && !target.isRemoved()) {
                if (target instanceof LivingEntity living) {
                    living.hurtTime = 10;
                    living.deathTime = 0;
                }
                submitEntity(dispatcher, target, partialTick, camState, camPos, poseStack, storage);
                submitted = true;
            }
        }

        boolean drawPlayerDirect = mc.player != null && playerOpacity >= 0.999f;
        if (drawPlayerDirect) {
            submitEntity(dispatcher, mc.player, partialTick, camState, camPos, poseStack, storage);
            submitted = true;
        }

        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.mul(camState.viewRotationMatrix);
        try {
            if (submitted) {
                try (FeatureRenderDispatcher.PreparedFrame prepared = renderer.featureRenderDispatcher().prepareFrame(storage)) {
                    if (!prepared.isEmpty()) {
                        try (RenderPass pass = encoder.createRenderPass(
                            () -> SSCUMod.MOD_ID + ":foreground_entities",
                            mainTarget.getColorTextureView(),
                            Optional.empty(),
                            mainTarget.getDepthTextureView(),
                            OptionalDouble.of(0.0)
                        )) {
                            RenderSystem.bindDefaultUniforms(pass);
                            FeatureRenderDispatcher.renderAllFeatures(pass, prepared);
                        }
                    }
                }
            }

            if (mc.player != null && !drawPlayerDirect && playerOpacity > 0.001f) {
                renderDitheredPlayer(mc, renderer, dispatcher, camState, camPos, partialTick, mainTarget, encoder, playerOpacity);
            }
        } finally {
            modelView.popMatrix();
        }
    }

    private void renderDitheredPlayer(
        Minecraft mc,
        GameRenderer renderer,
        EntityRenderDispatcher dispatcher,
        CameraRenderState camState,
        Vec3 camPos,
        float partialTick,
        RenderTarget mainTarget,
        CommandEncoder encoder,
        float opacity
    ) {
        if (playerDitherTarget == null) {
            playerDitherTarget = new TextureTarget(
                SSCUMod.MOD_ID + ":player_dither",
                mainTarget.width,
                mainTarget.height,
                mainTarget.getColorTexture().getFormat(),
                mainTarget.getDepthTexture().getFormat()
            );
        } else if (playerDitherTarget.width != mainTarget.width || playerDitherTarget.height != mainTarget.height) {
            playerDitherTarget.resize(mainTarget.width, mainTarget.height);
        }

        SubmitNodeStorage playerStorage = new SubmitNodeStorage();
        playerStorage.setUseImprovedTransparency(false);
        submitEntity(dispatcher, mc.player, partialTick, camState, camPos, new PoseStack(), playerStorage);

        try (FeatureRenderDispatcher.PreparedFrame prepared = renderer.featureRenderDispatcher().prepareFrame(playerStorage)) {
            if (prepared.isEmpty()) return;
            try (RenderPass pass = encoder.createRenderPass(
                () -> SSCUMod.MOD_ID + ":player_offscreen",
                playerDitherTarget.getColorTextureView(),
                Optional.of(CLEAR_TRANSPARENT),
                playerDitherTarget.getDepthTextureView(),
                OptionalDouble.of(0.0)
            )) {
                RenderSystem.bindDefaultUniforms(pass);
                FeatureRenderDispatcher.renderAllFeatures(pass, prepared);
            }
        }

        if (ditherUniformBuffer == null || ditherUniformBuffer.isClosed()) {
            ditherUniformBuffer = RenderSystem.getDevice().createBuffer(
                () -> SSCUMod.MOD_ID + ":dither_uniforms",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
                DITHER_UBO_SIZE
            );
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, DITHER_UBO_SIZE)
                .putFloat(opacity)
                .get();
            encoder.writeToBuffer(ditherUniformBuffer.slice(), data);
        }

        try (RenderPass pass = encoder.createRenderPass(
            () -> SSCUMod.MOD_ID + ":player_dither_composite",
            mainTarget.getColorTextureView(),
            Optional.empty()
        )) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(PLAYER_DITHER_PIPELINE));
            pass.setUniform(
                "PlayerSampler",
                playerDitherTarget.getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
            );
            pass.setUniform("DitherUniforms", ditherUniformBuffer);
            pass.draw(3, 1, 0, 0);
        }
    }

    private static void submitEntity(
        EntityRenderDispatcher dispatcher,
        Entity entity,
        float partialTick,
        CameraRenderState camState,
        Vec3 camPos,
        PoseStack poseStack,
        SubmitNodeStorage storage
    ) {
        EntityRenderState state = dispatcher.extractEntity(entity, partialTick);
        dispatcher.submit(
            state,
            camState,
            state.x - camPos.x,
            state.y - camPos.y,
            state.z - camPos.z,
            poseStack,
            storage
        );
    }

    private void updateProjectedCenter(Camera camera) {
        if (camera == null || targetWorldCenter == null) return;
        Vec3 delta = targetWorldCenter.subtract(camera.position());
        Vector4f projected = new Vector4f((float) delta.x, (float) delta.y, (float) delta.z, 1.0f);
        camera.getViewRotationProjectionMatrix(new Matrix4f()).transform(projected);
        if (projected.w <= 0.03f || !Float.isFinite(projected.w)) return;
        float ndcX = projected.x / projected.w;
        float ndcY = projected.y / projected.w;
        if (!Float.isFinite(ndcX) || !Float.isFinite(ndcY)) return;
        centerX = Math.clamp(0.5f + 0.5f * ndcX, 0.0f, 1.0f);
        centerY = Math.clamp(0.5f + 0.5f * ndcY, 0.0f, 1.0f);
    }

    public static void closeResources() {
        SSCUClient client = instance;
        if (client == null) return;
        if (client.uniformBuffer != null && !client.uniformBuffer.isClosed()) {
            client.uniformBuffer.close();
            client.uniformBuffer = null;
        }
        if (client.ditherUniformBuffer != null && !client.ditherUniformBuffer.isClosed()) {
            client.ditherUniformBuffer.close();
            client.ditherUniformBuffer = null;
        }
        if (client.playerDitherTarget != null) {
            client.playerDitherTarget.destroyBuffers();
            client.playerDitherTarget = null;
        }
    }
}
