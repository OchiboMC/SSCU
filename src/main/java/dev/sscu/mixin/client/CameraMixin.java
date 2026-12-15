package dev.sscu.mixin.client;

import dev.sscu.client.SSCUClient;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "alignWithEntity", at = @At("RETURN"))
    private void sscu$cinematicCamera(float fraction, CallbackInfo ci) {
        SSCUClient.CameraShot shot = SSCUClient.cinematicCamera((Camera) (Object) this, fraction);
        if (shot != null) {
            this.detached = shot.detached();
            setPosition(shot.pos());
            setRotation(shot.yaw(), shot.pitch());
        }
    }

    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void sscu$zoom(float fraction, CallbackInfoReturnable<Float> cir) {
        float previous = cir.getReturnValueF();
        float zoom = SSCUClient.fovMultiplier();
        if (zoom < 1.0f) {
            cir.setReturnValue(Math.max(Math.min(24.0f, previous), previous * zoom));
        }
    }
}
