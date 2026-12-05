package me.stolyy.heroes.ability.kit.marauder;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.physics.Interactions;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

public class MarauderGrip extends Hitscan {
    public MarauderGrip(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (hitStatus == null) {
            throw new IllegalStateException("MarauderGrip requires a 'status:' section");
        }
    }

    @Override
    protected void playHitEffects(Hero attacker, LivingEntity victim, Location hitLoc) {
        hitSound.play(attacker.getController().getLocation(), attacker.getController());
        hitVisual.play(victim.getBoundingBox().getCenter().toLocation(victim.getWorld()));
    }

    @Override
    protected void applyHitStatus(Hero attacker, LivingEntity victim) {
        StatusEffects.applyTo(victim, hitStatus, this, attacker, () -> pull(attacker, victim));
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        if (hit(attacker, victim)
                .damage(calcDamage(attacker, victim))
                .execute()) {
            applyHitStatus(attacker, victim);
        }
    }

    @Override
    protected void afterHit(Hero attacker, LivingEntity victim, Location hitLoc) {}

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        StatusEffects.removeAllFrom(this);
    }

    private void pull(Hero attacker, LivingEntity victim) {
        Interactions.on(attacker.getController().getEntity(), victim).abilityName(getName()).knockback(knockback).staticKnockback().execute();
    }
}
