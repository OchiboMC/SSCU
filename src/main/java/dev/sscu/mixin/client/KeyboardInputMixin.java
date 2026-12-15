package dev.sscu.mixin.client;

import dev.sscu.client.ChargeClient;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin extends ClientInput {
    @Inject(method = "tick", at = @At("TAIL"))
    private void sscu$lockMoveInputDuringCharge(CallbackInfo ci) {
        if (ChargeClient.isInputLocked()) {
            this.moveVector = Vec2.ZERO;
        }
    }
}
