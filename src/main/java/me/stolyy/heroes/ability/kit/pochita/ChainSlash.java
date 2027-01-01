package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.Energy;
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
 * {@code full_energy:} with a full bar. Every point of damage he deals with anything else gives {@code energy_per_damage}.
 */
public class ChainSlash extends BaseAbility {
    private final double energyPerDamage;
    private final double fullRadius;
    private final double fullDamage;
    private final double fullKnockback;
    private final SoundEffect activationSound;
    private final SoundEffect hitSound;
    private final VisualEffect waveVisual;

    private boolean slashing;

    public ChainSlash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.energyPerDamage = Configs.requireDouble(this.config, "energy_per_damage");
        ConfigurationSection full = Configs.requireSection(this.config, "full_energy");
        this.fullRadius = Configs.requireDouble(full, "radius");
        this.fullDamage = Configs.requireDouble(full, "damage");
        this.fullKnockback = Configs.requireDouble(full, "knockback");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.waveVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.wave_visual"));
    }

    @Override
    public void perform(Hero hero) {
        Energy energy = hero.getEnergy();
        double charge = Math.min(1.0, energy.getCurrentEnergy() / energy.getMaxEnergy());
        energy.setEnergy(0);
        slashing = true;
        try {
            slash(hero, between(radius, fullRadius, charge), between(damage, fullDamage, charge),
                    between(knockback, fullKnockback, charge));
        } finally {
            slashing = false;
        }
    }

    private static double between(double empty, double full, double charge) {
        return empty + (full - empty) * charge;
    }

    @Override
    public void onDamageDealt(Hero hero, LivingEntity victim, double amount) {
        if (slashing || hero.isRespawning()) return;
        hero.getEnergy().changeEnergy((float) (amount * energyPerDamage * Hero.resourceGainFrom(victim)));
    }

    private void slash(Hero hero, double radius, double damage, double knockback) {
        hero.getController().setVelocity(new Vector(0, 0, 0));

        hero.findAbility(ChainRev.class)
                .filter(ChainRev::isActive)
                .ifPresent(rev -> rev.cancelRev(hero));
        hero.findAbility(ChainBlitz.class).ifPresent(ChainBlitz::release);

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
