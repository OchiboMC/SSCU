package dev.sscu.mixin;

import dev.sscu.Knockout;
import dev.sscu.KnockoutHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class LivingEntityMixin implements KnockoutHolder {
    @Unique
    private Knockout sscu$knockout;

    @Unique
    private int sscu$hitstopTicks;

    @Unique
    private boolean sscu$keepRed;

    @Override
    public void sscu$startKnockout(Knockout knockout) {
        if (this.sscu$knockout == null) {
            this.sscu$knockout = knockout;
        }
    }

    @Override
    public void sscu$startHitstop(int ticks, boolean keepRed) {
        this.sscu$hitstopTicks = Math.max(this.sscu$hitstopTicks, ticks);
        this.sscu$keepRed |= keepRed;
        if (keepRed) {
            ((LivingEntity) (Object) this).hurtTime = 10;
        }
    }

    @Override
    public boolean sscu$isProtected() {
        return this.sscu$hitstopTicks > 0 || this.sscu$knockout != null;
    }

    @Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
    private void sscu$invulnerableDuringEffect(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (sscu$isProtected()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void sscu$tickHitstop(CallbackInfo ci) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (!(entity.level() instanceof ServerLevel)) return;
        if (sscu$hitstopTicks > 0) {
            sscu$hitstopTicks--;
            if (sscu$keepRed) {
                entity.hurtTime = 10;
            }
            if (sscu$hitstopTicks == 0) {
                sscu$keepRed = false;
            }
        }
    }

    @Inject(method = "tickDeath", at = @At("HEAD"), cancellable = true)
    private void sscu$tickKnockout(CallbackInfo ci) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (sscu$knockout != null && entity.level() instanceof ServerLevel level) {
            sscu$knockout.tick(level, entity);
            if (sscu$knockout.isHolding()) {
                entity.deathTime = 0;
                entity.hurtTime = 10;
                ci.cancel();
            }
        }
    }
}
