package dev.sscu.mixin.client;

import dev.sscu.client.ChargeClient;
import dev.sscu.client.SSCUClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    @Unique private boolean sscu$preserveOldPose;
    @Unique private double sscu$savedXo;
    @Unique private double sscu$savedYo;
    @Unique private double sscu$savedZo;
    @Unique private float sscu$savedYRotO;
    @Unique private float sscu$savedXRotO;
    @Unique private float sscu$savedYBodyRotO;
    @Unique private float sscu$savedYHeadRotO;

    @Inject(method = "tick", at = @At("HEAD"))
    private void sscu$captureOldPoseBeforeSkipTick(CallbackInfo ci) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        int id = self.getId();
        if (SSCUClient.isEntityHitstopped(id) && !SSCUClient.shouldStepEntity(id)) {
            sscu$preserveOldPose = true;
            sscu$savedXo = self.xo;
            sscu$savedYo = self.yo;
            sscu$savedZo = self.zo;
            sscu$savedYRotO = self.yRotO;
            sscu$savedXRotO = self.xRotO;
            sscu$savedYBodyRotO = self.yBodyRotO;
            sscu$savedYHeadRotO = self.yHeadRotO;
        } else {
            sscu$preserveOldPose = false;
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void sscu$restoreOldPoseAfterSkipTick(CallbackInfo ci) {
        if (!sscu$preserveOldPose) return;
        sscu$preserveOldPose = false;
        LocalPlayer self = (LocalPlayer) (Object) this;
        self.xo = sscu$savedXo;
        self.yo = sscu$savedYo;
        self.zo = sscu$savedZo;
        self.yRotO = sscu$savedYRotO;
        self.xRotO = sscu$savedXRotO;
        self.yBodyRotO = sscu$savedYBodyRotO;
        self.yHeadRotO = sscu$savedYHeadRotO;
    }

    @Inject(method = "aiStep", at = @At("HEAD"), cancellable = true)
    private void sscu$slowOrBrakeMovement(CallbackInfo ci) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        int id = self.getId();
        if (SSCUClient.isEntityHitstopped(id) && !SSCUClient.shouldStepEntity(id)) {
            ci.cancel();
            return;
        }
        if (ChargeClient.isVelocityBraked()) {
            Vec3 v = self.getDeltaMovement();
            self.setDeltaMovement(v.x * 0.1, v.y, v.z * 0.1);
        }
    }
}
