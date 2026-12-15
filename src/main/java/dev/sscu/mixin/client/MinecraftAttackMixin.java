package dev.sscu.mixin.client;

import dev.sscu.client.AttackInvoker;
import dev.sscu.client.ChargeClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class MinecraftAttackMixin implements AttackInvoker {
    @Shadow
    protected abstract boolean startAttack();

    @Override
    public boolean sscu$invokeStartAttack() {
        return startAttack();
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void sscu$interceptStartAttack(CallbackInfoReturnable<Boolean> cir) {
        if (ChargeClient.onStartAttack((Minecraft) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void sscu$interceptContinueAttack(boolean leftClick, CallbackInfo ci) {
        if (ChargeClient.shouldCancelContinueAttack()) {
            ci.cancel();
        }
    }
}
