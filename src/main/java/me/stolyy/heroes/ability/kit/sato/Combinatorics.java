package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Sato's passive ({@code type: combinatorics}): tracks the single orb he steers across Bloo, Radd and
 * Blurple, carries out the controls that act on it (recast, {@link SatoDownshift}, {@link SatoRelease},
 * {@link SatoSustain}), and owns Blurple, which comes from merging his Bloo and Radd or from
 * {@link FourEyes}.
 */
public class Combinatorics extends BaseAbility {
    private enum IndicatorDisplay { ACTION_BAR, SUBTITLE }

    private final double mergeRadius;
    private final int mergeDelayTicks;
    private final int barBlocks;
    private final SoundEffect mergeSound;
    private final VisualEffect mergeVisual;
    private final @Nullable IndicatorDisplay mergeDisplay;
    private final @Nullable Component mergeText;
    private final int mergeFadeIn;
    private final int mergeStay;
    private final int mergeFadeOut;
    private final BlurpleAbility blurple;

    private @Nullable SatoOrbAbility.OrbInstance steeredOrb;

    public Combinatorics(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.mergeRadius = Configs.requireDouble(this.config, "merge_radius");
        if (!Double.isFinite(this.mergeRadius) || this.mergeRadius <= 0) {
            throw new IllegalStateException("Combinatorics merge_radius must be > 0, got " + mergeRadius);
        }
        this.mergeDelayTicks = Configs.requireInt(this.config, "merge_delay_ticks");
        if (this.mergeDelayTicks < 0) {
            throw new IllegalStateException("Combinatorics merge_delay_ticks must be >= 0, got " + mergeDelayTicks);
        }
        this.barBlocks = Configs.requireInt(this.config, "bar_blocks");
        if (this.barBlocks <= 0) {
            throw new IllegalStateException("Combinatorics bar_blocks must be > 0, got " + barBlocks);
        }
        this.mergeSound = SoundEffect.optional(this.config, "visuals.merge_sound");
        this.mergeVisual = VisualEffect.optional(this.config, "visuals.merge_visual");
        ConfigurationSection indSec = this.config.getConfigurationSection("visuals.merge_indicator");
        if (indSec != null) {
            this.mergeDisplay = IndicatorDisplay.valueOf(Configs.requireString(indSec, "display").toUpperCase());
            this.mergeText = MiniMessage.miniMessage().deserialize(Configs.requireString(indSec, "text"));
            this.mergeFadeIn = this.mergeDisplay == IndicatorDisplay.SUBTITLE ? Configs.requireInt(indSec, "fade_in_ticks") : 0;
            this.mergeStay = this.mergeDisplay == IndicatorDisplay.SUBTITLE ? Configs.requireInt(indSec, "stay_ticks") : 0;
            this.mergeFadeOut = this.mergeDisplay == IndicatorDisplay.SUBTITLE ? Configs.requireInt(indSec, "fade_out_ticks") : 0;
        } else {
            this.mergeDisplay = null;
            this.mergeText = null;
            this.mergeFadeIn = 0;
            this.mergeStay = 0;
            this.mergeFadeOut = 0;
        }
        this.blurple = new BlurpleAbility(Configs.requireSection(this.config, "blurple"), skin, getType());
    }

    @Nullable SatoOrbAbility.OrbInstance steeredOrb() {
        return steeredOrb;
    }

    /** Takes control of {@code orb}; the one steered before keeps its last velocity. */
    void steer(SatoOrbAbility.OrbInstance orb) {
        if (steeredOrb != null && steeredOrb != orb) {
            steeredOrb.setGuided(false);
        }
        steeredOrb = orb;
        orb.setGuided(true);
    }

    /** One gear up for the orb he steers; any other orb he takes control of, in the gear it was last in. */
    void recast(SatoOrbAbility.OrbInstance orb) {
        if (orb == steeredOrb) {
            orb.shiftGear(1);
        } else {
            steer(orb);
            orb.playRetakeSound();
        }
        orb.addInputLifespan();
    }

    /** One gear down for the orb he steers. */
    void slowSteeredOrb() {
        steeredOrb.shiftGear(-1);
        steeredOrb.addInputLifespan();
    }

    /** Lets go of the orb he steers, scaling its velocity by {@code speedMult} (0 parks it). */
    void releaseSteeredOrb(double speedMult) {
        steeredOrb.releaseGuiding(speedMult);
        steeredOrb.addInputLifespan();
        steeredOrb = null;
    }

    void onOrbEnded(SatoOrbAbility.OrbInstance orb) {
        if (steeredOrb == orb) {
            steeredOrb = null;
        }
    }

    /** Every orb he has out, of all three kinds. */
    List<SatoOrbAbility.OrbInstance> liveOrbs(Hero hero) {
        List<SatoOrbAbility.OrbInstance> orbs = new ArrayList<>(hero.requireAbility(Bloo.class).activeOrbs());
        orbs.addAll(hero.requireAbility(Radd.class).activeOrbs());
        orbs.addAll(blurple.activeOrbs());
        return orbs;
    }

    /** True while a Blurple made by a merge is out, which locks both colours. */
    boolean isMergedBlurpleActive() {
        return blurple.mergedOrb() != null;
    }

    /** The Blurple a recast acts on: the one he steers, else the newest; {@code null} when none is out. */
    @Nullable SatoOrbAbility.OrbInstance recastableBlurple() {
        return isSteeringBlurple() ? steeredOrb : blurple.activeOrb();
    }

    boolean isSteeringBlurple() {
        return steeredOrb != null && steeredOrb.ability() == blurple;
    }

    /** Fires a Blurple from his eyes, as during the ultimate. It does not lock the colours. */
    void fireBlurple(Hero hero) {
        blurple.fire(hero);
    }

    int barBlocks() {
        return barBlocks;
    }

    SatoOrbAbility blurple() {
        return blurple;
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
        List<SatoOrbAbility.OrbInstance> blooOrbs = hero.requireAbility(Bloo.class).activeOrbs();
        List<SatoOrbAbility.OrbInstance> raddOrbs = hero.requireAbility(Radd.class).activeOrbs();
        if (blooOrbs.isEmpty() || raddOrbs.isEmpty()) return;

        double maxDistSq = mergeRadius * mergeRadius;
        for (SatoOrbAbility.OrbInstance blooOrb : blooOrbs) {
            if (blooOrb.ticksAlive() < mergeDelayTicks) continue;
            Location blooLoc = blooOrb.getLocation();
            if (blooLoc.getWorld() == null) continue;
            for (SatoOrbAbility.OrbInstance raddOrb : raddOrbs) {
                if (raddOrb.ticksAlive() < mergeDelayTicks) continue;
                Location raddLoc = raddOrb.getLocation();
                if (!blooLoc.getWorld().equals(raddLoc.getWorld())) continue;
                if (blooLoc.distanceSquared(raddLoc) > maxDistSq) continue;

                Location midpoint = blooLoc.clone().add(raddLoc).multiply(0.5);
                Vector dir = resolveMergeDirection(hero, blooOrb);

                blooOrb.consumeForMerge();
                raddOrb.consumeForMerge();

                mergeSound.play(midpoint, hero.getController());
                mergeVisual.play(midpoint, dir, hero.getSkin().getId());
                if (mergeText != null && mergeDisplay != null && hero.getController() != null) {
                    if (mergeDisplay == IndicatorDisplay.ACTION_BAR) {
                        hero.getController().sendActionBar(mergeText);
                    } else {
                        hero.getController().sendTitle(Component.empty(), mergeText,
                                mergeFadeIn, mergeStay, mergeFadeOut);
                    }
                }

                blurple.spawnMerged(hero, midpoint, dir);
                return;
            }
        }
    }

    private Vector resolveMergeDirection(Hero hero, SatoOrbAbility.OrbInstance fallbackOrb) {
        if (!hero.isRespawning() && !hero.isEliminated()) {
            Controller c = hero.getController();
            Location eye = c != null ? c.getEyeLocation() : null;
            if (eye != null) {
                return eye.getDirection().normalize();
            }
        }
        return steeredOrb != null ? steeredOrb.lastHeading() : fallbackOrb.lastHeading();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        blurple.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        steeredOrb = null;
        blurple.onOwnerLost(hero);
    }

    @Override
    public void perform(Hero hero) {}

    /**
     * Child ability owning Blurple's hits and {@code ult_charge_ms} so stats and the kill feed
     * report {@code "Blurple"} instead of {@code "Combinatorics"}. Its numbers are multipliers:
     * speed, radius and lifespan on the shared orb block, damage on Bloo's plus Radd's, and
     * knockback on Radd's.
     */
    private static final class BlurpleAbility extends SatoOrbAbility {
        private final double damageMult;
        private final double knockbackMult;
        private final double cooldownMult;
        private boolean lastHitChargesUltimate;

        BlurpleAbility(ConfigurationSection config, HeroSkin skin, AbilityType slotType) {
            super(config, skin, slotType, new OrbScale(
                    Configs.requireDouble(config, "speed_mult"),
                    Configs.requireDouble(config, "radius_mult"),
                    Configs.requireDouble(config, "lifespan_mult")));
            this.damageMult = Configs.requireDouble(this.config, "damage_mult");
            this.knockbackMult = Configs.requireDouble(this.config, "knockback_mult");
            this.cooldownMult = Configs.requireDouble(this.config, "cooldown_mult");
            if (!(cooldownMult >= 0 && cooldownMult <= 1)) {
                throw new IllegalStateException("Blurple cooldown_mult must be 0 to 1, got " + cooldownMult);
            }
            this.piercesWalls = Configs.requireBoolean(this.config, "ignores_walls");
        }

        private final class BlurpleOrb extends OrbInstance {
            private final boolean fromMerge;

            BlurpleOrb(Hero hero, Location start, Vector direction, ShotParams shot, boolean fromMerge) {
                super(hero, start, direction, shot);
                this.fromMerge = fromMerge;
            }
        }

        void spawnMerged(Hero hero, Location midpoint, Vector direction) {
            spawn(hero, midpoint, direction, true);
        }

        void fire(Hero hero) {
            Location start = getStartLocation(hero);
            if (!PracticeManager.isWithinPracticeBounds(hero, start)) return;
            spawn(hero, start, getDirection(start), false);
        }

        private void spawn(Hero hero, Location start, Vector direction, boolean fromMerge) {
            ShotParams shot = shotParamsFor(hero);
            shot.fireSound().play(start, hero.getController());
            BlurpleOrb orb = new BlurpleOrb(hero, start, direction, shot, fromMerge);
            activeProjectiles.add(orb);
            combinatorics(hero).steer(orb);
        }

        @Nullable OrbInstance mergedOrb() {
            for (OrbInstance orb : activeOrbs()) {
                if (((BlurpleOrb) orb).fromMerge) return orb;
            }
            return null;
        }

        @Override
        protected void onOrbExpired(Hero hero, OrbInstance orb) {
            if (!((BlurpleOrb) orb).fromMerge) return;
            hero.requireAbility(Bloo.class).resolveAfterMerge(hero, cooldownMult);
            hero.requireAbility(Radd.class).resolveAfterMerge(hero, cooldownMult);
        }

        @Override
        protected double calcDamage(Hero hero, LivingEntity victim) {
            return (hero.requireAbility(Bloo.class).getDamage() + hero.requireAbility(Radd.class).getDamage()) * damageMult;
        }

        @Override
        protected double calcKnockback(Hero hero, LivingEntity victim) {
            return hero.requireAbility(Radd.class).getKnockback() * knockbackMult;
        }

        @Override
        protected boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb) {
            lastHitChargesUltimate = ((BlurpleOrb) orb).fromMerge;
            return super.applyOrbHit(hero, victim, orb);
        }

        /** Blurples fired by the ultimate never charge it, like every other ultimate hit. */
        @Override
        public long ultChargeMs(Hero hero) {
            return lastHitChargesUltimate ? super.ultChargeMs(hero) : 0L;
        }
    }
}
