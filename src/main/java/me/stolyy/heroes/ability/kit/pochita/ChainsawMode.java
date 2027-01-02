package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Chainsaw Mode (SMASH, {@code type: chainsawmode}): for {@code active_duration} everything he lands leaves a saw in
 * the enemy that cleaves them {@code cleave.hits} more times, {@code cleave.interval_ticks} apart and without
 * knockback. An enemy has one saw in them at a time. Chain Rush leaves none: it ends in a full {@link ChainSlash}
 * instead, which costs no energy. Speed and knockback come from {@code modifiers:}.
 */
public class ChainsawMode extends ActiveAbility {
    private final double cleaveDamage;
    private final int cleaveHits;
    private final int cleaveInterval;
    private final SoundEffect cleaveSound;
    private final VisualEffect cleaveVisual;
    private final SoundEffect motorSound;
    private final int motorInterval;
    private final SoundEffect biteSound;
    private final SoundEffect endSound;

    private final List<Saw> saws = new ArrayList<>();
    private int age;
    private boolean rushing;

    private record Saw(LivingEntity victim, int hitsLeft, int nextAt) {}

    public ChainsawMode(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection cleave = Configs.requireSection(this.config, "cleave");
        this.cleaveDamage = Configs.requireDouble(cleave, "damage");
        this.cleaveHits = Configs.requireInt(cleave, "hits");
        this.cleaveInterval = Configs.requireInt(cleave, "interval_ticks");
        if (cleaveHits < 1 || cleaveInterval < 1) {
            throw new IllegalStateException("Chainsaw Mode cleave.hits and cleave.interval_ticks must be >= 1");
        }
        this.cleaveSound = SoundEffect.optional(this.config, "visuals.cleave_sound");
        this.cleaveVisual = VisualEffect.optional(this.config, "visuals.cleave_visual");
        this.motorSound = SoundEffect.optional(this.config, "visuals.motor_sound");
        this.motorInterval = Configs.requireInt(this.config, "visuals.motor_interval_ticks");
        if (motorInterval < 1) throw new IllegalStateException("Chainsaw Mode motor_interval_ticks must be >= 1, got " + motorInterval);
        this.biteSound = SoundEffect.optional(this.config, "visuals.bite_sound");
        this.endSound = SoundEffect.optional(this.config, "visuals.end_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        rushing = hero.requireAbility(ChainRev.class).isActive();
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (isActive()) biteSound.play(victim.getEyeLocation(), hero.getController());
        leaveSaw(victim);
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        if (ability != this && !(ability instanceof ChainRev)) leaveSaw(victim);
    }

    private void leaveSaw(LivingEntity victim) {
        if (!isActive() || saws.stream().anyMatch(saw -> saw.victim().getUniqueId().equals(victim.getUniqueId()))) return;
        saws.add(new Saw(victim, cleaveHits, age + cleaveInterval));
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (age % motorInterval == 0) motorSound.play(hero.getController().getLocation(), hero.getController());
        boolean wasRushing = rushing;
        rushing = hero.requireAbility(ChainRev.class).isActive();
        if (wasRushing && !rushing && !hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            hero.requireAbility(ChainSlash.class).unleash(hero);
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        endSound.play(hero.getController().getLocation(), hero.getController());
    }

    // Runs past the ult's end too, so a saw left in time still does its work.
    @Override
    protected void onAlwaysTick(Hero hero) {
        age++;
        for (Saw saw : List.copyOf(saws)) {
            if (age < saw.nextAt() || !saws.remove(saw)) continue;
            LivingEntity victim = saw.victim();
            if (!victim.isValid() || !Hitbox.isAlive(victim)
                    || !GameManager.canTarget(hero.getController().getEntity(), victim)) continue;
            // Put back first: this hit can end the game, which clears the list.
            if (saw.hitsLeft() > 1) saws.add(new Saw(victim, saw.hitsLeft() - 1, age + cleaveInterval));
            cleaveSound.play(victim.getEyeLocation(), hero.getController());
            cleaveVisual.play(victim.getEyeLocation(), hero.getSkin().getId());
            hit(hero, victim).damage(cleaveDamage).execute();
        }
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        saws.clear();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        saws.clear();
    }
}
