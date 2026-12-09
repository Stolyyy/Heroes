package me.stolyy.heroes.ability.kit.marauder;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.physics.Interactions;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

public class MarauderGrip extends Hitscan {
    /** Everyone the cast in progress has seized (a hit that was refused does not count), so its trail can run to each of them. */
    private final List<LivingEntity> seized = new ArrayList<>();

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

    /** One trail from the caster to each enemy seized; a Grip that caught nobody still shows where it reached. */
    @Override
    protected void displayTrail(Hero hero, Location start, Vector direction, double distance) {
        if (seized.isEmpty()) {
            super.displayTrail(hero, start, direction, distance);
            return;
        }
        for (LivingEntity victim : seized) {
            Vector toVictim = victim.getBoundingBox().getCenter().subtract(start.toVector());
            double reach = toVictim.length();
            // No direction to draw along when the victim's centre is the start point itself.
            if (reach < 1.0e-6) continue;
            trailVisual.playAlong(start, toVictim, reach, trailSpacing, hero.getSkin().getId());
        }
        seized.clear();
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
            seized.add(victim);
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
