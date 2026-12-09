package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.Map;

/**
 * Green Hood's ultimate ({@code type: thunderarrow}): arms up to {@code shots} lightning-charged
 * arrows for {@code armed_window} seconds. Each impact calls down instant lightning and detonates
 * an AoE that applies a trap/paralyze status blended from Net Arrow.
 */
public class ThunderArrow extends BaseAbility implements ArmedShot {
    private final int maxShots;
    private final int armedWindowTicks;
    private final double forceMultiplier;
    private final Aoe aoe;
    private final SoundEffect activationSound;
    private final SoundEffect thunderSound;

    private int shotsRemaining = 0;
    private int armedTicksLeft = 0;

    public ThunderArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException("ThunderArrow requires cooldown_starts: RESOLVE");
        }
        this.maxShots = Configs.requireInt(this.config, "shots");
        this.armedWindowTicks = (int) Math.round(Configs.requireDouble(this.config, "armed_window") * Heroes.TICKS_PER_SECOND);
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.aoe = new Aoe(Configs.requireSection(this.config, "aoe"), this);
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.thunderSound = SoundEffect.optional(this.config, "visuals.thunder_sound");
    }

    @Override
    public boolean isArmed() {
        return shotsRemaining > 0;
    }

    @Override
    public boolean hasPriority() {
        return true;
    }

    @Override
    public void disarm() {
        shotsRemaining = 0;
        armedTicksLeft = 0;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isArmed() && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        shotsRemaining = maxShots;
        armedTicksLeft = armedWindowTicks;
        Armable.disarmOthers(hero, this);
        activationSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.greenhood.thunder-armed",
                Map.of("shots", String.valueOf(shotsRemaining))));
    }

    @Override
    public boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim,
                               double charge, int overchargeTicks, double force) {
        shotsRemaining--;
        if (shotsRemaining <= 0) {
            armedTicksLeft = 0;
            resolveCooldown(hero);
        }
        double speed = bow.launchSpeed(force, forceMultiplier);
        bow.launch(arrow, aim, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                strike(h, victim.getLocation(), a.getVelocity());
                a.remove();
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                strike(h, a.getLocation(), a.getVelocity());
                a.remove();
            }
        });
        return true;
    }

    private void strike(Hero hero, Location loc, Vector dir) {
        if (!PracticeManager.isWithinPracticeBounds(hero, loc)) return;
        if (loc.getWorld() != null) {
            loc.getWorld().strikeLightningEffect(loc);
        }
        thunderSound.play(loc, hero.getController());
        aoe.detonate(loc, dir, hero, null, 0.0, 0.0);
    }

    @Override
    protected void onTick(Hero hero) {
        if (shotsRemaining <= 0) return;
        if (--armedTicksLeft <= 0) {
            disarm();
            resolveCooldown(hero);
        } else if (hero.getController() != null) {
            double secs = armedTicksLeft / (double) Heroes.TICKS_PER_SECOND;
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.greenhood.thunder-timer",
                    Map.of("shots", String.valueOf(shotsRemaining), "seconds", String.format("%.1f", secs))));
        }
    }

    @Override
    public void onDeath(Hero hero) {
        disarm();
        StatusEffects.removeAllFrom(this);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        disarm();
        StatusEffects.removeAllFrom(this);
        super.onOwnerLost(hero);
    }
}
