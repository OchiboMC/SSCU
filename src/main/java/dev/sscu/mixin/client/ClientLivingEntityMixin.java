package dev.sscu.mixin.client;

import dev.sscu.client.SSCUClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class ClientLivingEntityMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void sscu$slowRemoteAndMobTick(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.level().isClientSide()) return;
        int id = self.getId();
        if (!SSCUClient.isEntityHitstopped(id)) return;

        if (SSCUClient.shouldKeepRed(id)) {
            self.hurtTime = 10;
            self.deathTime = 0;
        }

        if (!(self instanceof LocalPlayer) && !SSCUClient.shouldStepEntity(id)) {
            ci.cancel();
        }
    }

    @Redirect(
        method = "baseTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity$SwingState;tick()V")
    )
    private void sscu$slowSwingTick(LivingEntity.SwingState swingState) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.level().isClientSide() || SSCUClient.shouldStepEntity(self.getId())) {
            swingState.tick();
        }
    }

    @ModifyVariable(method = "getSwingAnimation", at = @At("HEAD"), argsOnly = true)
    private float sscu$slowSwingAnimation(float partialTick) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.level().isClientSide() && SSCUClient.isEntityHitstopped(self.getId())) {
            return SSCUClient.slowPartialTick(self.getId(), partialTick);
        }
        return partialTick;
    }
}
