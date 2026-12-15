package dev.sscu.mixin.client;

import dev.sscu.ChargeSyncPayload;
import dev.sscu.client.ChargeClient;
import dev.sscu.client.SSCUClient;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    @ModifyVariable(method = "extractEntity", at = @At("HEAD"), argsOnly = true)
    private float sscu$slowEntityPartialTick(float partialTick, Entity entity) {
        if (SSCUClient.isEntityHitstopped(entity.getId())) {
            return SSCUClient.slowPartialTick(entity.getId(), partialTick);
        }
        return partialTick;
    }

    @Inject(method = "extractEntity", at = @At("RETURN"))
    private void sscu$orientChargingBody(Entity entity, float partialTick, CallbackInfoReturnable<EntityRenderState> cir) {
        if (!(cir.getReturnValue() instanceof AvatarRenderState avatar)) return;
        ChargeClient.AnimState anim = ChargeClient.animationFor(avatar.id);
        if (anim == null) return;

        float baseYaw = entity.getYRot();
        if (anim.phase() == ChargeSyncPayload.PHASE_CHARGING) {
            // Camera is at +90 deg (true right side). Body faces +80 deg (10 deg right of camera).
            avatar.bodyRot = baseYaw + 80.0f;
            // Head faces +20 deg (70 deg right of camera -> -60 deg relative to body).
            avatar.yRot = -60.0f;
            avatar.xRot = 0.0f;
        } else if (anim.phase() == ChargeSyncPayload.PHASE_SWINGING) {
            float ease = 1.0f - (float) Math.pow(1.0f - anim.swingProgress(), 3.0);
            // Body twists from +80 deg (10 deg right) to -8 deg (98 deg right of camera)
            float bodyOffset = 80.0f + (-88.0f) * ease;
            // Head transitions smoothly from +20 deg (70 deg right) to +10 deg (80 deg right)
            float headWorldOffset = 20.0f + (-10.0f) * ease;
            avatar.bodyRot = baseYaw + bodyOffset;
            avatar.yRot = headWorldOffset - bodyOffset;
            avatar.xRot = 0.0f;
        }
    }
}
