package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Punishgers' standalone Minigun primary ({@code type: punishgersminigun}): rapid hitscan with
 * additive knockback, distance knockback falloff, movement slow while firing, Executioner hooks,
 * and clip-hit notifications for {@link HeavyTracer}.
 */
public class PunishgersMinigun extends Hitscan {
    private final double movementPenaltyMultiplier;
    private final int penaltyLingerTicks;
    private final double kbFalloffStart;
    private final double kbFalloffEnd;
    private final double kbFalloffMinMult;
    private final boolean additiveKnockback;

    private boolean penaltyActive;
    private int ticksSinceLastShot;
    private boolean unlimitedAmmo;
    private boolean penaltyDisabled;
    private int lastObservedAmmo = -1;
    private @Nullable String heldModelSkinOverride;

    public PunishgersMinigun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.movementPenaltyMultiplier = Configs.requireDouble(this.config, "movement_penalty_multiplier");
        this.penaltyLingerTicks = Configs.requireInt(this.config, "penalty_linger_ticks");
        this.kbFalloffStart = Configs.requireDouble(this.config, "kb_falloff_start");
        this.kbFalloffEnd = Configs.requireDouble(this.config, "kb_falloff_end");
        this.kbFalloffMinMult = Configs.requireDouble(this.config, "kb_falloff_min_mult");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (hero.getSmashAbility() instanceof BaseAbility ult && ult.isWindingUp()) {
            return false;
        }
        return super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        if (unlimitedAmmo && ammo != null) {
            ammo.setAmmo(ammo.getMax());
        }
        super.perform(hero);
        ticksSinceLastShot = 0;
        if (!penaltyDisabled && !penaltyActive) {
            penaltyActive = true;
            hero.getAttributes().addSpeedMultiplier(hero.getController(), this, movementPenaltyMultiplier);
        }
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        boolean landed = hit(attacker, victim)
                .damage(calcDamage(attacker, victim))
                .knockback(calcKnockback(attacker, victim))
                .direction(currentDirection)
                .accumulate(additiveKnockback)
                .knockbackFalloff(kbFalloffStart, kbFalloffEnd, kbFalloffMinMult)
                .execute();
        if (landed) {
            attacker.findAbility(HeavyTracer.class)
                    .ifPresent(tracer -> tracer.onMinigunHit(attacker, victim, hitLoc, currentDirection));
        }
    }

    @Override
    protected void onRangedTick(Hero hero) {
        ticksSinceLastShot++;
        if (penaltyActive && ticksSinceLastShot > penaltyLingerTicks) {
            penaltyActive = false;
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
        if (ammo != null) {
            int current = ammo.getCurrent();
            if (lastObservedAmmo >= 0 && current > lastObservedAmmo && !unlimitedAmmo) {
                hero.findAbility(HeavyTracer.class).ifPresent(HeavyTracer::onClipReloaded);
            }
            lastObservedAmmo = current;
        }
    }

    void setUnlimitedAmmo(boolean unlimited) {
        this.unlimitedAmmo = unlimited;
        if (unlimited && ammo != null) {
            ammo.refill();
        }
    }

    void setPenaltyDisabled(Hero hero, boolean disabled) {
        this.penaltyDisabled = disabled;
        if (disabled && penaltyActive) {
            penaltyActive = false;
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    void drainClip(Hero hero) {
        if (ammo != null) {
            ammo.drain();
            if (ammo.getReloadSound() != null) {
                ammo.getReloadSound().play(hero.getController());
            }
        }
        hero.findAbility(HeavyTracer.class).ifPresent(HeavyTracer::onClipReloaded);
    }

    void setHeldModelSkinOverride(Hero hero, @Nullable String skinOverride) {
        this.heldModelSkinOverride = skinOverride;
        String texture = CosmeticManager.defaultHeldTexture(hero);
        if (heldModelSkinOverride != null) {
            CosmeticManager.setHeldModel(hero, texture, heldModelSkinOverride);
        } else {
            CosmeticManager.setHeldModel(hero, texture);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clearPenalty(hero);
        lastObservedAmmo = -1;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clearPenalty(hero);
        lastObservedAmmo = -1;
    }

    private void clearPenalty(Hero hero) {
        if (penaltyActive) {
            penaltyActive = false;
            if (hero.getController() != null) {
                hero.getAttributes().removeSpeedModifier(hero.getController(), this);
            }
        }
    }
}
