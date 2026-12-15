package dev.sscu.mixin.client;

import dev.sscu.client.SSCUClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void sscu$lockCameraDuringImpact(double movementTime, CallbackInfo ci) {
        if (SSCUClient.isActive()) {
            ci.cancel();
        }
    }
}
