package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.Energy;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Pokita's sneak ({@code type: chainslash}): stops him dead, ends a Chain Rush or a {@link ChainBlitz} pull and cleaves everyone around him. It spends
 * all of his energy: radius, damage and knockback go from their normal values with none to the ones in
 * {@code full_energy:} with a full bar. With {@code activation: TICK} it goes off by itself instead: once the bar is
 * full, his next jab that lands sets off the full slash, without stopping him or anything he is doing. Every point of damage he deals with anything else gives {@code energy_per_damage}.
 */
public class ChainSlash extends BaseAbility {
    private final double energyPerDamage;
    private final double fullRadius;
    private final double fullDamage;
    private final double fullKnockback;
    private final SoundEffect activationSound;
    private final SoundEffect hitSound;
    private final VisualEffect waveVisual;

    private final boolean automatic;
    private final SoundEffect readySound;
    private final VisualEffect readyVisual;

    private boolean slashing;
    private boolean ready;
    private boolean jabLanded;

    public ChainSlash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.energyPerDamage = Configs.requireDouble(this.config, "energy_per_damage");
        ConfigurationSection full = Configs.requireSection(this.config, "full_energy");
        this.fullRadius = Configs.requireDouble(full, "radius");
        this.fullDamage = Configs.requireDouble(full, "damage");
        this.fullKnockback = Configs.requireDouble(full, "knockback");
        this.automatic = type == AbilityType.PASSIVE;
        this.readySound = SoundEffect.optional(this.config, "visuals.ready_sound");
        this.readyVisual = VisualEffect.optional(this.config, "visuals.ready_visual");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.waveVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.wave_visual"));
    }

    @Override
    public void perform(Hero hero) {
        Energy energy = hero.getEnergy();
        double charge = Math.min(1.0, energy.getCurrentEnergy() / energy.getMaxEnergy());
        energy.setEnergy(0);
        slashAt(hero, charge);
    }

    /** The slash of a full bar, without using any energy or stopping him. */
    void unleash(Hero hero) {
        slashAt(hero, 1.0);
    }

    private void slashAt(Hero hero, double charge) {
        slashing = true;
        try {
            slash(hero, between(radius, fullRadius, charge), between(damage, fullDamage, charge),
                    between(knockback, fullKnockback, charge));
        } finally {
            slashing = false;
        }
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (automatic && ready) jabLanded = true;
    }

    // The slash waits for the tick after the jab, whose own knockback would otherwise replace the slash's.
    @Override
    protected void onTick(Hero hero) {
        if (!automatic || hero.isRespawning()) return;
        if (jabLanded) {
            jabLanded = false;
            ready = false;
            perform(hero);
            return;
        }
        boolean full = hero.getEnergy().getCurrentEnergy() >= hero.getEnergy().getMaxEnergy();
        if (full && !ready) readySound.play(hero.getController().getLocation(), hero.getController());
        ready = full;
        if (ready) readyVisual.play(hero.getController().getCenter());
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        ready = false;
        jabLanded = false;
    }

    private static double between(double empty, double full, double charge) {
        return empty + (full - empty) * charge;
    }

    @Override
    public void onDamageDealt(Hero hero, LivingEntity victim, double amount) {
        if (slashing || hero.isRespawning()) return;
        hero.getEnergy().changeEnergy((float) (amount * energyPerDamage * Hero.resourceGainFrom(victim)));
    }

    private static void stop(Hero hero) {
        hero.getController().setVelocity(new Vector(0, 0, 0));
        hero.findAbility(ChainRev.class)
                .filter(ChainRev::isActive)
                .ifPresent(rev -> rev.cancelRev(hero));
        hero.findAbility(ChainBlitz.class).ifPresent(chain -> chain.release(hero));
    }

    private void slash(Hero hero, double radius, double damage, double knockback) {
        if (!automatic) stop(hero);

        activationSound.play(hero.getController().getLocation(), hero.getController());
        waveVisual.play(hero.getController().getCenter(), null, radius);

        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(hero.getController().getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .execute();
                })
                .check();
    }
}
