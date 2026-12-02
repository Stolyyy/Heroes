package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Sato's passive ({@code type: combinatorics}): tracks the single currently guided orb across Bloo,
 * Radd, and Blurple, merges overlapping own Bloo + Radd orbs into a guided wall-piercing Blurple
 * child ability, and starts Bloo/Radd's deferred cooldowns when Blurple expires.
 */
public class Combinatorics extends BaseAbility {
    private final double mergeDistanceFactor;
    private final SoundEffect mergeSound;
    private final VisualEffect mergeVisual;
    private final BlurpleAbility blurple;

    private @Nullable SatoOrbAbility.OrbInstance guidedOrb;

    public Combinatorics(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.mergeDistanceFactor = Configs.requireDouble(this.config, "merge_distance_factor");
        if (!Double.isFinite(this.mergeDistanceFactor) || this.mergeDistanceFactor <= 0) {
            throw new IllegalStateException("Combinatorics merge_distance_factor must be > 0, got " + mergeDistanceFactor);
        }
        this.mergeSound = SoundEffect.optional(this.config, "visuals.merge_sound");
        this.mergeVisual = VisualEffect.optional(this.config, "visuals.merge_visual");
        this.blurple = new BlurpleAbility(Configs.requireSection(this.config, "blurple"), skin, getType());
    }

    /** Transfers guiding authority to {@code orb}; the previously guided orb keeps its last velocity. */
    void onOrbGuided(SatoOrbAbility.OrbInstance orb) {
        if (guidedOrb != null && guidedOrb != orb) {
            guidedOrb.setGuided(false);
        }
        guidedOrb = orb;
        orb.setGuided(true);
    }

    void onOrbEnded(SatoOrbAbility.OrbInstance orb) {
        if (guidedOrb == orb) {
            guidedOrb = null;
        }
    }

    boolean isBlurpleActive() {
        return blurple.activeOrb() != null;
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected void onTick(Hero hero) {
        blurple.tick(hero);
        checkMerge(hero);
    }

    private void checkMerge(Hero hero) {
        if (isBlurpleActive()) return;
        Bloo bloo = hero.findAbility(Bloo.class).orElse(null);
        Radd radd = hero.findAbility(Radd.class).orElse(null);
        if (bloo == null || radd == null) return;

        SatoOrbAbility.OrbInstance blooOrb = bloo.activeOrb();
        SatoOrbAbility.OrbInstance raddOrb = radd.activeOrb();
        if (blooOrb == null || raddOrb == null) return;

        Location blooLoc = blooOrb.getLocation();
        Location raddLoc = raddOrb.getLocation();
        if (blooLoc.getWorld() == null || !blooLoc.getWorld().equals(raddLoc.getWorld())) return;

        double mergeDist = (blooOrb.effectiveRadius() + raddOrb.effectiveRadius()) * mergeDistanceFactor;
        if (blooLoc.distanceSquared(raddLoc) > mergeDist * mergeDist) return;

        Location midpoint = blooLoc.clone().add(raddLoc).multiply(0.5);
        boolean ultActive = hero.findAbility(FourEyes.class).map(FourEyes::isActive).orElse(false);
        boolean empowered = ultActive || blooOrb.isEmpowered() || raddOrb.isEmpowered();

        Vector dir = resolveMergeDirection(hero, blooOrb);

        bloo.consumeForMerge(blooOrb);
        radd.consumeForMerge(raddOrb);

        mergeSound.play(midpoint, hero.getController());
        mergeVisual.play(midpoint, dir, hero.getSkin().getId());

        SatoOrbAbility.OrbInstance blurpleOrb = blurple.spawnMerged(hero, midpoint, dir, empowered);
        onOrbGuided(blurpleOrb);
    }

    private Vector resolveMergeDirection(Hero hero, SatoOrbAbility.OrbInstance fallbackOrb) {
        if (!hero.isRespawning() && !hero.isEliminated()) {
            Controller c = hero.getController();
            Location eye = c != null ? c.getEyeLocation() : null;
            if (eye != null) {
                return eye.getDirection().normalize();
            }
        }
        return guidedOrb != null ? guidedOrb.lastHeading() : fallbackOrb.lastHeading();
    }

    private void onBlurpleEnded(Hero hero, SatoOrbAbility.OrbInstance orb) {
        onOrbEnded(orb);
        if (!orb.isOwnerLost()) {
            hero.findAbility(Bloo.class).ifPresent(b -> b.resolveOrbCooldown(hero));
            hero.findAbility(Radd.class).ifPresent(r -> r.resolveOrbCooldown(hero));
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        blurple.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        guidedOrb = null;
        blurple.onOwnerLost(hero);
    }

    @Override
    public void perform(Hero hero) {}

    /**
     * Child ability owning Blurple's hits and {@code ult_charge_ms} so stats and the kill feed
     * report {@code "Blurple"} instead of {@code "Combinatorics"}.
     */
    private class BlurpleAbility extends SatoOrbAbility {

        BlurpleAbility(ConfigurationSection config, HeroSkin skin, AbilityType slotType) {
            super(config, skin, slotType);
        }

        OrbInstance spawnMerged(Hero hero, Location midpoint, Vector direction, boolean empowered) {
            double effectiveRadius = snapshotRadius(hero, empowered);
            ShotParams shot = shotParamsFor(hero);
            shot.fireSound().play(midpoint, hero.getController());
            OrbInstance orb = new OrbInstance(hero, midpoint, direction, shot, empowered, effectiveRadius, true);
            activeProjectiles.add(orb);
            return orb;
        }

        @Override
        protected void onOrbEnded(Hero hero, OrbInstance orb) {
            Combinatorics.this.onBlurpleEnded(hero, orb);
        }

        @Override
        protected void resolveOrbCooldown(Hero hero) {
            // Blurple has no cooldown of its own; Bloo & Radd resolve when Blurple ends.
        }

        @Override
        protected boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb) {
            boolean accepted = hit(hero, victim)
                    .damage(calcDamage(hero, victim))
                    .knockback(0.0)
                    .execute();
            if (accepted) {
                hitSound.play(victim.getEyeLocation(), hero.getController());
                hitVisual.play(victim.getEyeLocation());
                applyHitStatus(hero, victim);
            }
            return accepted;
        }
    }
}
