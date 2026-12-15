package dev.sscu.client;

import dev.sscu.ChargeActionPayload;
import dev.sscu.ChargeMath;
import dev.sscu.ChargeSyncPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

public final class ChargeClient {
    private static final double LUNGE_SPEED = 0.62;

    public enum LocalState {
        IDLE,
        PENDING,
        CHARGING,
        SWINGING,
        RETURNING
    }

    public record AnimState(byte phase, float chargeRatio, float swingProgress, double chargeElapsedSec, double timeSec) {}

    private static final class RemoteAnim {
        byte phase;
        float chargeRatio;
        double phaseElapsedSec;
        long lastUpdateNs;

        RemoteAnim(byte phase, float chargeRatio, long startedNs) {
            this.phase = phase;
            this.chargeRatio = chargeRatio;
            this.phaseElapsedSec = 0.0;
            this.lastUpdateNs = startedNs;
        }

        void advance(long now, int entityId) {
            double dt = Math.clamp((now - lastUpdateNs) * 1e-9, 0.0, 0.1);
            lastUpdateNs = now;
            double scale = SSCUClient.isEntityHitstopped(entityId) ? 0.1 : 1.0;
            phaseElapsedSec += dt * scale;
        }
    }

    private static ChargeClient instance;
    private static boolean bypassAttackHook;

    private LocalState state = LocalState.IDLE;
    private Object world;
    private long stateStartNs;
    private double swingElapsedSec;
    private long swingLastUpdateNs;
    private long cameraEnterStartNs;
    private long cameraReturnStartNs;
    private float releasedRatio;

    private Vec3 startCamPos;
    private float startCamYaw;
    private float startCamPitch;
    private Vec3 lastFrontCamPos;
    private float lastFrontCamYaw;
    private float lastFrontCamPitch;

    private final Map<Integer, RemoteAnim> remoteAnims = new HashMap<>();

    static void init() {
        instance = new ChargeClient();
        ClientPlayNetworking.registerGlobalReceiver(
            ChargeSyncPayload.TYPE,
            (payload, ctx) -> ctx.client().execute(() -> instance.acceptSync(payload, ctx.client()))
        );
        ClientTickEvents.START_CLIENT_TICK.register(instance::onClientTick);
    }

    private void acceptSync(ChargeSyncPayload payload, Minecraft mc) {
        if (mc.level == null) return;
        if (mc.player != null && payload.playerId() == mc.player.getId()) {
            return;
        }
        if (payload.phase() == ChargeSyncPayload.PHASE_IDLE) {
            remoteAnims.remove(payload.playerId());
        } else {
            remoteAnims.put(payload.playerId(), new RemoteAnim(payload.phase(), payload.chargeRatio(), System.nanoTime()));
        }
    }

    public static boolean onStartAttack(Minecraft mc) {
        ChargeClient client = instance;
        if (client == null || bypassAttackHook) return false;
        return client.handleStartAttack(mc);
    }

    public static boolean shouldCancelContinueAttack() {
        ChargeClient client = instance;
        if (client == null) return false;
        return client.state == LocalState.PENDING
            || client.state == LocalState.CHARGING
            || client.state == LocalState.SWINGING;
    }

    public static boolean isInputLocked() {
        ChargeClient client = instance;
        if (client == null) return false;
        return client.state == LocalState.CHARGING || client.state == LocalState.SWINGING;
    }

    public static boolean isVelocityBraked() {
        ChargeClient client = instance;
        if (client == null) return false;
        return client.state == LocalState.CHARGING;
    }

    private boolean handleStartAttack(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gui.screen() != null) return false;

        if (state == LocalState.CHARGING || state == LocalState.SWINGING || state == LocalState.PENDING) {
            return true;
        }

        if (!mc.player.onGround() || !isHoldingSword(mc) || !isMoveKeyDown(mc) || mc.player.isSpectator()) {
            return false;
        }

        world = mc.level;
        state = LocalState.PENDING;
        stateStartNs = System.nanoTime();
        return true;
    }

    private void onClientTick(Minecraft mc) {
        if (mc.player == null || mc.level == null || world != mc.level) {
            if (state != LocalState.IDLE) {
                resetLocalState();
            }
            remoteAnims.clear();
            world = mc.level;
            return;
        }

        long now = System.nanoTime();
        cleanupRemoteAnims(now);
        updateLocalState(mc, now);
    }

    private void updateLocalState(Minecraft mc, long now) {
        if (state == LocalState.IDLE) return;

        boolean validContext = mc.gui.screen() == null && isHoldingSword(mc) && mc.player.isAlive() && !mc.player.isSpectator();
        boolean attackHeld = mc.options.keyAttack.isDown();
        double elapsed = (now - stateStartNs) * 1e-9;

        switch (state) {
            case PENDING -> {
                if (!validContext || !mc.player.onGround()) {
                    resetLocalState();
                    return;
                }
                if (!attackHeld) {
                    resetLocalState();
                    triggerVanillaAttack(mc);
                    return;
                }
                if (elapsed >= ChargeMath.GRACE_SECONDS) {
                    beginCharge(mc, now);
                }
            }
            case CHARGING -> {
                if (!validContext) {
                    sendAction(ChargeActionPayload.ACTION_CANCEL, 0.0f);
                    beginCameraReturn(now);
                    return;
                }
                float ratio = (float) ChargeMath.chargeRatio(elapsed);
                if (!attackHeld || elapsed >= ChargeMath.MAX_HOLD_SECONDS) {
                    releasedRatio = ratio;
                    sendAction(ChargeActionPayload.ACTION_RELEASE, ratio);
                    applyForwardLunge(mc);
                    state = LocalState.SWINGING;
                    stateStartNs = now;
                    swingElapsedSec = 0.0;
                    swingLastUpdateNs = now;
                }
            }
            case SWINGING -> {
                advanceLocalSwing(mc, now);
                if (swingElapsedSec >= ChargeMath.SWING_DURATION_SECONDS) {
                    if (SSCUClient.isFinishCameraActive()) {
                        resetLocalState();
                    } else {
                        beginCameraReturn(now);
                    }
                }
            }
            case RETURNING -> {
                double returnElapsed = (now - cameraReturnStartNs) * 1e-9;
                if (returnElapsed >= ChargeMath.CAMERA_RETURN_SECONDS) {
                    resetLocalState();
                }
            }
            default -> {}
        }
    }

    private void applyForwardLunge(Minecraft mc) {
        if (mc.player == null) return;
        double yawRad = Math.toRadians(mc.player.getYRot());
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
        Vec3 vel = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(forward.x * LUNGE_SPEED, vel.y, forward.z * LUNGE_SPEED);
    }

    private void beginCharge(Minecraft mc, long now) {
        Camera cam = mc.gameRenderer.mainCamera();
        startCamPos = cam.position();
        startCamYaw = cam.yRot();
        startCamPitch = cam.xRot();
        lastFrontCamPos = startCamPos;
        lastFrontCamYaw = startCamYaw;
        lastFrontCamPitch = startCamPitch;

        state = LocalState.CHARGING;
        stateStartNs = now;
        cameraEnterStartNs = now;
        sendAction(ChargeActionPayload.ACTION_START, 0.0f);
    }

    private void beginCameraReturn(long now) {
        state = LocalState.RETURNING;
        cameraReturnStartNs = now;
    }

    private void resetLocalState() {
        state = LocalState.IDLE;
        stateStartNs = 0;
        releasedRatio = 0.0f;
    }

    private void triggerVanillaAttack(Minecraft mc) {
        bypassAttackHook = true;
        try {
            ((AttackInvoker) mc).sscu$invokeStartAttack();
        } finally {
            bypassAttackHook = false;
        }
    }

    private void advanceLocalSwing(Minecraft mc, long now) {
        if (state != LocalState.SWINGING) return;
        double dt = Math.clamp((now - swingLastUpdateNs) * 1e-9, 0.0, 0.1);
        swingLastUpdateNs = now;
        boolean slowed = mc != null && mc.player != null && SSCUClient.isEntityHitstopped(mc.player.getId());
        swingElapsedSec += dt * (slowed ? 0.1 : 1.0);
    }

    private void cleanupRemoteAnims(long now) {
        Iterator<Map.Entry<Integer, RemoteAnim>> it = remoteAnims.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, RemoteAnim> entry = it.next();
            RemoteAnim anim = entry.getValue();
            anim.advance(now, entry.getKey());
            if (anim.phase == ChargeSyncPayload.PHASE_SWINGING && anim.phaseElapsedSec >= ChargeMath.SWING_DURATION_SECONDS) {
                it.remove();
            } else if (anim.phase == ChargeSyncPayload.PHASE_CHARGING && anim.phaseElapsedSec >= ChargeMath.MAX_HOLD_SECONDS + 0.5) {
                it.remove();
            }
        }
    }

    public static AnimState animationFor(int entityId) {
        ChargeClient client = instance;
        if (client == null) return null;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        double timeSec = now * 1e-9;

        if (mc != null && mc.player != null && entityId == mc.player.getId()) {
            if (client.state == LocalState.CHARGING) {
                double elapsed = (now - client.stateStartNs) * 1e-9;
                return new AnimState(
                    ChargeSyncPayload.PHASE_CHARGING,
                    (float) ChargeMath.chargeRatio(elapsed),
                    0.0f,
                    elapsed,
                    timeSec
                );
            }
            if (client.state == LocalState.SWINGING) {
                client.advanceLocalSwing(mc, now);
                float prog = (float) Math.clamp(client.swingElapsedSec / ChargeMath.SWING_DURATION_SECONDS, 0.0, 1.0);
                return new AnimState(
                    ChargeSyncPayload.PHASE_SWINGING,
                    client.releasedRatio,
                    prog,
                    0.0,
                    timeSec
                );
            }
            return null;
        }

        RemoteAnim remote = client.remoteAnims.get(entityId);
        if (remote == null) return null;
        remote.advance(now, entityId);
        if (remote.phase == ChargeSyncPayload.PHASE_CHARGING) {
            return new AnimState(
                ChargeSyncPayload.PHASE_CHARGING,
                (float) ChargeMath.chargeRatio(remote.phaseElapsedSec),
                0.0f,
                remote.phaseElapsedSec,
                timeSec
            );
        }
        if (remote.phase == ChargeSyncPayload.PHASE_SWINGING) {
            float prog = (float) Math.clamp(remote.phaseElapsedSec / ChargeMath.SWING_DURATION_SECONDS, 0.0, 1.0);
            return new AnimState(
                ChargeSyncPayload.PHASE_SWINGING,
                remote.chargeRatio,
                prog,
                0.0,
                timeSec
            );
        }
        return null;
    }

    static SSCUClient.CameraShot cinematicCamera(Camera camera, float partialTick) {
        ChargeClient client = instance;
        if (client == null || camera == null || camera.isPanoramicMode()) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) return null;

        long now = System.nanoTime();

        if (client.state == LocalState.CHARGING || client.state == LocalState.SWINGING) {
            double enterElapsed = (now - client.cameraEnterStartNs) * 1e-9;
            double t = Math.clamp(enterElapsed / ChargeMath.CAMERA_ENTER_SECONDS, 0.0, 1.0);
            double ease = 1.0 - Math.pow(1.0 - t, 3.0);

            Vec3 interpFoot = mc.player.getPosition(partialTick);
            Vec3 playerEye = interpFoot.add(0.0, mc.player.getEyeHeight(), 0.0);
            Vec3 playerCenter = interpFoot.add(0.0, mc.player.getBbHeight() * 0.5, 0.0);

            double yawRad = Math.toRadians(mc.player.getViewYRot(partialTick));
            Vec3 forward = new Vec3(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
            Vec3 right = new Vec3(-forward.z, 0.0, forward.x);

            Vec3 desiredPos = playerCenter
                .add(right.scale(4.8))
                .add(0.0, 0.25, 0.0);

            Vec3 sidePos = clipCamera(mc, playerEye, desiredPos);
            Vec3 look = playerCenter.add(0.0, 0.15, 0.0).subtract(sidePos);
            float sideYaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
            float sidePitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));

            Vec3 pos = client.startCamPos != null ? client.startCamPos.lerp(sidePos, ease) : sidePos;
            float yaw = client.startCamPos != null
                ? (float) (client.startCamYaw + Math.IEEEremainder(sideYaw - client.startCamYaw, 360.0) * ease)
                : sideYaw;
            float pitch = client.startCamPos != null
                ? (float) (client.startCamPitch + (sidePitch - client.startCamPitch) * ease)
                : sidePitch;

            client.lastFrontCamPos = pos;
            client.lastFrontCamYaw = yaw;
            client.lastFrontCamPitch = pitch;
            return new SSCUClient.CameraShot(pos, yaw, pitch, true);
        }

        if (client.state == LocalState.RETURNING && client.lastFrontCamPos != null) {
            double rt = Math.clamp(((now - client.cameraReturnStartNs) * 1e-9) / ChargeMath.CAMERA_RETURN_SECONDS, 0.0, 1.0);
            double ease = rt * rt * (3.0 - 2.0 * rt);

            Vec3 targetPos = camera.position();
            float targetYaw = camera.yRot();
            float targetPitch = camera.xRot();

            Vec3 pos = client.lastFrontCamPos.lerp(targetPos, ease);
            float yaw = (float) (client.lastFrontCamYaw + Math.IEEEremainder(targetYaw - client.lastFrontCamYaw, 360.0) * ease);
            float pitch = (float) (client.lastFrontCamPitch + (targetPitch - client.lastFrontCamPitch) * ease);

            Vec3 interpEye = mc.player.getPosition(partialTick).add(0.0, mc.player.getEyeHeight(), 0.0);
            boolean keepDetached = camera.isDetached() || pos.distanceTo(interpEye) > 0.55;
            return new SSCUClient.CameraShot(pos, yaw, pitch, keepDetached);
        }

        return null;
    }

    static boolean shouldHideFirstPersonHand(Camera camera) {
        ChargeClient client = instance;
        if (client == null) return false;
        if (client.state == LocalState.CHARGING || client.state == LocalState.SWINGING) return true;
        return client.state == LocalState.RETURNING && camera != null && camera.isDetached();
    }

    private static Vec3 clipCamera(Minecraft mc, Vec3 from, Vec3 to) {
        BlockHitResult hit = mc.level.clip(new ClipContext(
            from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player
        ));
        if (hit.getType() == HitResult.Type.MISS) return to;
        Vec3 ray = to.subtract(from);
        double len = ray.length();
        if (len <= 1e-4) return from;
        double safeDist = Math.max(0.45, hit.getLocation().distanceTo(from) - 0.28);
        return from.add(ray.scale(safeDist / len));
    }

    private static boolean isHoldingSword(Minecraft mc) {
        return mc.player != null && mc.player.getMainHandItem().is(ItemTags.SWORDS);
    }

    private static boolean isMoveKeyDown(Minecraft mc) {
        return mc.options.keyUp.isDown()
            || mc.options.keyDown.isDown()
            || mc.options.keyLeft.isDown()
            || mc.options.keyRight.isDown();
    }

    private static void sendAction(byte action, float ratio) {
        if (ClientPlayNetworking.canSend(ChargeActionPayload.TYPE)) {
            ClientPlayNetworking.send(new ChargeActionPayload(action, ratio));
        }
    }
}
