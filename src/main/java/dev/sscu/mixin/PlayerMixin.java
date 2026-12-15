package dev.sscu.mixin;

import dev.sscu.Flight;
import dev.sscu.HitstopPayload;
import dev.sscu.ImpactPayload;
import dev.sscu.Knockout;
import dev.sscu.KnockoutHolder;
import dev.sscu.SmashDamageHolder;
import dev.sscu.VanillaSoundConfig;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(Player.class)
abstract class PlayerMixin implements SmashDamageHolder {
    private static final double SYNC_RANGE_SQ = 128.0 * 128.0;
    private static final double SPEAR_FINISHER_SPEED_BPS = 7.0;

    @Unique
    private boolean sscu$smashActive;

    @Unique
    private float sscu$smashMultiplier = 1.0f;

    @Unique
    private boolean sscu$pendingMaceSmash;

    @Unique
    private boolean sscu$attackTargetWasAlive;

    @Unique
    private boolean sscu$stabTargetWasAlive;

    @Unique
    private double sscu$stabRelSpeedBps;

    @Override
    public void sscu$beginSmash(float multiplier) {
        this.sscu$smashActive = true;
        this.sscu$smashMultiplier = multiplier;
    }

    @Override
    public void sscu$endSmash() {
        this.sscu$smashActive = false;
        this.sscu$smashMultiplier = 1.0f;
    }

    @Override
    public boolean sscu$isSmashing() {
        return this.sscu$smashActive;
    }

    @Inject(method = "getAttackStrengthScale", at = @At("HEAD"), cancellable = true)
    private void sscu$fullStrengthForSmash(float adjustTicks, CallbackInfoReturnable<Float> cir) {
        if (this.sscu$smashActive) {
            cir.setReturnValue(1.0f);
        }
    }

    @Inject(method = "canCriticalAttack", at = @At("HEAD"), cancellable = true)
    private void sscu$forceCriticalOnSmash(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (this.sscu$smashActive && target instanceof LivingEntity) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "baseDamageScaleFactor", at = @At("RETURN"), cancellable = true)
    private void sscu$applyChargeMultiplier(CallbackInfoReturnable<Float> cir) {
        if (this.sscu$smashActive && this.sscu$smashMultiplier > 1.0f) {
            cir.setReturnValue(cir.getReturnValueF() * this.sscu$smashMultiplier);
        }
    }

    @Inject(method = "attack", at = @At("HEAD"))
    private void sscu$beforeAttack(Entity target, CallbackInfo ci) {
        Player self = (Player) (Object) this;
        this.sscu$pendingMaceSmash = self.getMainHandItem().getItem() instanceof MaceItem && MaceItem.canSmashAttack(self);
        this.sscu$attackTargetWasAlive = target instanceof LivingEntity living && !living.isDeadOrDying();
    }

    @Inject(method = "attack", at = @At("RETURN"))
    private void sscu$afterAttack(Entity target, CallbackInfo ci) {
        boolean maceSmash = this.sscu$pendingMaceSmash;
        boolean wasAlive = this.sscu$attackTargetWasAlive;
        this.sscu$pendingMaceSmash = false;
        this.sscu$attackTargetWasAlive = false;

        if (!wasAlive || (!maceSmash && !this.sscu$smashActive)) return;
        if (!((Object) this instanceof ServerPlayer attacker)) return;
        if (!(target instanceof LivingEntity living) || !living.isDeadOrDying()) return;

        int attackerDelay = this.sscu$smashActive ? 0 : 1;
        sscu$triggerFinisher(attacker, living, attackerDelay);
    }

    @Inject(method = "stabAttack", at = @At("HEAD"))
    private void sscu$beforeStabAttack(
        EquipmentSlot slot,
        Entity target,
        float damage,
        boolean doDamage,
        boolean doKnockback,
        boolean doDismount,
        CallbackInfoReturnable<Boolean> cir
    ) {
        Player self = (Player) (Object) this;
        this.sscu$stabTargetWasAlive = target instanceof LivingEntity living && !living.isDeadOrDying();
        if (doDamage && self.isUsingItem() && this.sscu$stabTargetWasAlive) {
            Vec3 look = self.getLookAngle();
            double attackerProj = look.dot(KineticWeapon.getMotion(self));
            double targetProj = look.dot(KineticWeapon.getMotion(target));
            this.sscu$stabRelSpeedBps = Math.max(0.0, attackerProj - targetProj) * 20.0;
        } else {
            this.sscu$stabRelSpeedBps = 0.0;
        }
    }

    @Inject(method = "stabAttack", at = @At("RETURN"))
    private void sscu$afterStabAttack(
        EquipmentSlot slot,
        Entity target,
        float damage,
        boolean doDamage,
        boolean doKnockback,
        boolean doDismount,
        CallbackInfoReturnable<Boolean> cir
    ) {
        boolean wasAlive = this.sscu$stabTargetWasAlive;
        double relSpeedBps = this.sscu$stabRelSpeedBps;
        this.sscu$stabTargetWasAlive = false;
        this.sscu$stabRelSpeedBps = 0.0;

        if (!cir.getReturnValueZ() || !doDamage || !wasAlive || relSpeedBps < SPEAR_FINISHER_SPEED_BPS) return;
        if (!((Object) this instanceof ServerPlayer attacker)) return;
        if (!(target instanceof LivingEntity living) || !living.isDeadOrDying()) return;

        sscu$triggerFinisher(attacker, living, 1);
    }

    @Unique
    private static void sscu$triggerFinisher(ServerPlayer attacker, LivingEntity living, int attackerDelay) {
        Vec3 center = living.getBoundingBox().getCenter();
        ((KnockoutHolder) attacker).sscu$startHitstop(Flight.HOLD_TICKS, false);
        ((KnockoutHolder) living).sscu$startHitstop(Flight.HOLD_TICKS, true);

        if (living instanceof Mob && !(living instanceof EnderDragon) && !(living instanceof WitherBoss)) {
            ((KnockoutHolder) living).sscu$startKnockout(new Knockout(living, attacker));
        }

        List<VanillaSoundConfig.Entry> uiSounds = VanillaSoundConfig.entries(VanillaSoundConfig.Group.IMPACT);

        if (ServerPlayNetworking.canSend(attacker, ImpactPayload.TYPE)) {
            ServerPlayNetworking.send(attacker, new ImpactPayload(living.getId(), center, uiSounds));
        }

        if (attacker.level() instanceof ServerLevel level) {
            VanillaSoundConfig.playExcept(VanillaSoundConfig.Group.IMPACT, level, center, attacker);

            HitstopPayload hitstop = new HitstopPayload(attacker.getId(), living.getId(), Flight.HOLD_TICKS, attackerDelay);
            for (ServerPlayer viewer : level.players()) {
                if (viewer == attacker || viewer.distanceToSqr(center) <= SYNC_RANGE_SQ) {
                    if (ServerPlayNetworking.canSend(viewer, HitstopPayload.TYPE)) {
                        ServerPlayNetworking.send(viewer, hitstop);
                    }
                }
            }
        }
    }
}
