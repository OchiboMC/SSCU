package dev.sscu.mixin.client;

import dev.sscu.ChargeSyncPayload;
import dev.sscu.client.ChargeClient;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidModel.class)
abstract class HumanoidModelMixin<T extends HumanoidRenderState> extends EntityModel<T> {
    @Shadow @Final public ModelPart head;
    @Shadow @Final public ModelPart body;
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;
    @Shadow @Final public ModelPart rightLeg;
    @Shadow @Final public ModelPart leftLeg;

    protected HumanoidModelMixin(ModelPart root) {
        super(root);
    }

    @Inject(
        method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V",
        at = @At("TAIL")
    )
    private void sscu$applySmashPose(T state, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderState avatar)) return;
        ChargeClient.AnimState anim = ChargeClient.animationFor(avatar.id);
        if (anim == null) return;

        float ratio = anim.chargeRatio();
        if (anim.phase() == ChargeSyncPayload.PHASE_CHARGING) {
            // Body is at +80 deg (10 deg right of camera).
            // Head looks 70 deg right of camera (+20 deg world -> -60 deg relative to body).
            head.xRot = 0.0f;
            head.yRot = (float) Math.toRadians(-60.0);
            head.zRot = 0.0f;

            body.xRot = 0.0f;
            body.yRot = 0.0f;
            body.zRot = 0.0f;

            leftArm.xRot = 0.0f;
            leftArm.yRot = 0.0f;
            leftArm.zRot = 0.0f;

            rightLeg.xRot = 0.0f;
            rightLeg.yRot = 0.0f;
            rightLeg.zRot = 0.0f;

            leftLeg.xRot = 0.0f;
            leftLeg.yRot = 0.0f;
            leftLeg.zRot = 0.0f;

            rightArm.xRot = 0.0f;
            rightArm.yRot = (float) Math.toRadians(80.0);
            rightArm.zRot = (float) Math.toRadians(98.0);

            if (ratio > 0.0f && ratio < 1.0f) {
                int step = (int) Math.floor(anim.chargeElapsedSec() * 35.0);
                float rx = hashSigned(step, 1);
                float ry = hashSigned(step, 2);
                float rz = hashSigned(step, 3);
                float rTilt = hashSigned(step, 4);

                float accel = (float) Math.pow(ratio, 2.2);
                float posAmp = 1.7f * accel;
                ModelPart rootPart = this.root();
                rootPart.x += rx * posAmp;
                rootPart.y += ry * posAmp * 0.45f;
                rootPart.z += rz * posAmp;

                // Roll around the camera view axis (local Z axis) up to +/- 2 deg as shake accelerates
                rootPart.zRot += (float) Math.toRadians(rTilt * 2.0 * accel);
            }
        } else if (anim.phase() == ChargeSyncPayload.PHASE_SWINGING) {
            float ease = 1.0f - (float) Math.pow(1.0f - anim.swingProgress(), 3.0);
            float bodyOffset = lerp(80.0f, -8.0f, ease);
            float headWorldOffset = lerp(20.0f, 10.0f, ease);

            head.xRot = 0.0f;
            head.yRot = (float) Math.toRadians(headWorldOffset - bodyOffset);
            head.zRot = 0.0f;

            body.xRot = 0.0f;
            body.yRot = 0.0f;
            body.zRot = 0.0f;

            rightArm.xRot = lerp(0.0f, (float) Math.toRadians(-55.0), ease);
            rightArm.yRot = lerp((float) Math.toRadians(80.0), 0.0f, ease);
            rightArm.zRot = lerp((float) Math.toRadians(98.0), 0.0f, ease);

            leftArm.xRot = lerp(0.0f, (float) Math.toRadians(60.0), ease);
            leftArm.yRot = 0.0f;
            leftArm.zRot = 0.0f;

            rightLeg.xRot = lerp(0.0f, (float) Math.toRadians(70.0), ease);
            rightLeg.yRot = 0.0f;
            rightLeg.zRot = 0.0f;

            leftLeg.xRot = lerp(0.0f, (float) Math.toRadians(-70.0), ease);
            leftLeg.yRot = 0.0f;
            leftLeg.zRot = 0.0f;
        }
    }

    private static float hashSigned(int step, int salt) {
        int h = step * 0x27d4eb2d ^ (salt * 0x165667b1);
        h = (h ^ (h >>> 15)) * 0x85ebca6b;
        h = (h ^ (h >>> 13)) * 0xc2b2ae35;
        h = h ^ (h >>> 16);
        return ((h & 0xFFFF) / 32767.5f) - 1.0f;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
