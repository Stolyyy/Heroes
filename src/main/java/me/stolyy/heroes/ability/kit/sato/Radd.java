package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Sato's secondary ({@code type: radd}): a large guided repelling orb that deals heavy damage and
 * launches enemies away from the orb's center while clamping the knockback direction against the
 * half-plane perpendicular to caster→orb so victims are never pushed back toward Sato.
 */
public class Radd extends SatoOrbAbility {

    public Radd(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb) {
        Vector kbDir = computeHalfPlaneDirection(hero, victim, orb);
        boolean accepted = hit(hero, victim)
                .damage(calcDamage(hero, victim))
                .knockback(calcKnockback(hero, victim))
                .direction(kbDir)
                .execute();
        if (accepted) {
            hitSound.play(victim.getEyeLocation(), hero.getController());
            hitVisual.play(victim.getEyeLocation());
            applyHitStatus(hero, victim);
        }
        return accepted;
    }

    /**
     * Points away from the orb's center toward the victim, projected onto the plane through the orb
     * perpendicular to {@code caster -> orb} whenever the raw vector would push back toward Sato.
     * Falls back to the orb's heading when Sato is dead or respawning.
     */
    private Vector computeHalfPlaneDirection(Hero hero, LivingEntity victim, OrbInstance orb) {
        Vector orbCenter = orb.getLocation().toVector();
        Vector forward = null;
        if (!hero.isRespawning() && !hero.isEliminated()) {
            Controller c = hero.getController();
            Location casterCenter = c != null ? c.getCenter() : null;
            if (casterCenter != null) {
                Vector fromCaster = orbCenter.clone().subtract(casterCenter.toVector());
                if (fromCaster.lengthSquared() > 1e-6) {
                    forward = fromCaster.normalize();
                }
            }
        }
        if (forward == null) {
            forward = orb.lastHeading();
        }

        Vector away = victim.getBoundingBox().getCenter().subtract(orbCenter);
        if (away.lengthSquared() < 1e-6) {
            return forward;
        }
        away.normalize();

        double dot = away.dot(forward);
        if (dot < 0) {
            // Strip any component pointing back toward the caster; at worst parallel to the plane.
            away.subtract(forward.clone().multiply(dot));
            if (away.lengthSquared() < 1e-6) {
                return forward;
            }
            away.normalize();
        }
        return away;
    }
}
