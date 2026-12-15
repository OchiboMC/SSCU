package dev.sscu.mixin.client;

import dev.sscu.client.SSCUClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V",
            shift = At.Shift.AFTER
        )
    )
    private void sscu$renderImpact(CallbackInfo ci) {
        SSCUClient.renderAfterLevel((GameRenderer) (Object) this);
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void sscu$hideFirstPersonHand(CallbackInfo ci) {
        if (SSCUClient.shouldHideFirstPersonHand(((GameRenderer) (Object) this).mainCamera())) {
            ci.cancel();
        }
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void sscu$closeResources(CallbackInfo ci) {
        SSCUClient.closeResources();
    }
}
