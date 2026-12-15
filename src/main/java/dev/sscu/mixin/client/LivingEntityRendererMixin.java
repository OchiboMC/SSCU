package dev.sscu.mixin.client;

import dev.sscu.ChargeSyncPayload;
import dev.sscu.client.ChargeClient;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntityRenderer.class)
abstract class LivingEntityRendererMixin<S extends LivingEntityRenderState> {
    @Inject(method = "getWhiteOverlayProgress", at = @At("RETURN"), cancellable = true)
    private void sscu$whiteChargeWave(S state, CallbackInfoReturnable<Float> cir) {
        if (!(state instanceof AvatarRenderState avatar)) return;
        ChargeClient.AnimState anim = ChargeClient.animationFor(avatar.id);
        if (anim == null || anim.phase() != ChargeSyncPayload.PHASE_CHARGING) return;

        double wave = (Math.sin(anim.chargeElapsedSec() * 40.0) * 0.5 + 0.5) * 0.7;
        float progress = (float) Math.clamp(wave / 0.75, 0.0, 1.0);
        cir.setReturnValue(Math.max(cir.getReturnValueF(), progress));
    }
}
