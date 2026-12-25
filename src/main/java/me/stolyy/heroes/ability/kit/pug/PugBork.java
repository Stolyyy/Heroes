package me.stolyy.heroes.ability.kit.pug;

import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Pug's Sonic Bork ({@code type: pugbork}): fires as a multi-stage expanding wave across
 * {@code stages} successive ticks (default 3: 1/3, 2/3, 3/3 of {@code range}). All stages share
 * one hit history so each enemy is hit at most once, knockback steps down per stage from
 * {@code knockback} to {@code min_knockback}, and oriented ring visuals draw only across the
 * newly extended slice each tick.
 */
public class PugBork extends Cone {
    private final double minKnockback;
    private final int stages;

    private Location pressOrigin;
    private Location waveOrigin;
    private Vector waveDirection;
    private double waveMaxRange;
    private int currentStage = 0;
    private final Map<UUID, Long> waveHits = new HashMap<>();

    public PugBork(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.minKnockback = Configs.requireDouble(this.config, "min_knockback");
        this.stages = Math.max(1, Configs.requireInt(this.config, "stages"));
    }

    @Override
    protected void onCast(Hero hero) {
        super.onCast(hero);
        pressOrigin = hero.getController().getEyeLocation();
    }

    @Override
    public void perform(Hero hero) {
        Location start = pressOrigin != null ? pressOrigin.clone() : hero.getController().getEyeLocation();
        Vector dir = start.getDirection().normalize();
        double effectiveRange = PracticeManager.clampPracticeRange(hero, start, dir, range);
        if (effectiveRange <= 0) return;

        activationSound.play(hero.getController().getLocation(), hero.getController());

        waveOrigin = start;
        waveDirection = dir;
        waveMaxRange = effectiveRange;
        waveHits.clear();
        currentStage = 1;
        fireStage(hero, 1);
        if (stages <= 1) {
            clearWave();
        }
    }

    @Override
    protected void onConeTick(Hero hero) {
        if (currentStage <= 0 || waveOrigin == null) return;
        if (hero.isRespawning() || hero.isEliminated()
                || hero.getController() == null || hero.getController().getEntity() == null) {
            clearWave();
            return;
        }
        currentStage++;
        if (currentStage > stages) {
            clearWave();
            return;
        }
        fireStage(hero, currentStage);
        if (currentStage >= stages) {
            clearWave();
        }
    }

    private void fireStage(Hero hero, int stage) {
        double prevDist = waveMaxRange * ((stage - 1) / (double) stages);
        double stageRange = waveMaxRange * (stage / (double) stages);
        double endRadius = minRadius + (stageRange / range) * (radius - minRadius);

        LivingEntity self = hero.getController().getEntity();
        Hitbox.cone(waveOrigin, waveDirection, minRadius, endRadius, stageRange)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .checkWalls(!piercesWalls)
                .shareHitHistory(waveHits)
                .onHit(victim -> onHit(hero, victim, waveDirection))
                .check();

        displayStageSlice(hero, waveOrigin, waveDirection, prevDist, stageRange);
    }

    private void displayStageSlice(Hero hero, Location start, Vector direction, double fromDist, double toDist) {
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        double first = Math.max(spacing, Math.ceil((fromDist + 1e-6) / spacing) * spacing);
        for (double d = first; d <= toDist + 1e-6; d += spacing) {
            double clampedD = Math.min(d, toDist);
            double r = minRadius + (clampedD / range) * (radius - minRadius);
            Location loc = start.clone().add(direction.clone().multiply(clampedD));
            if (arena == null || arena.contains(loc)) {
                coneVisual.play(loc, direction, r, hero.getSkin().getId());
            }
        }
        if (currentStage >= stages) {
            Location endLoc = start.clone().add(direction.clone().multiply(toDist));
            if (arena == null || arena.contains(endLoc)) {
                double endRadius = minRadius + (toDist / range) * (radius - minRadius);
                ringVisual.play(endLoc, direction, endRadius, hero.getSkin().getId());
            }
        }
    }

    @Override
    protected double calcKnockback(Hero hero, LivingEntity victim) {
        if (stages <= 1) return knockback;
        double frac = (Math.max(1, currentStage) - 1) / (double) (stages - 1);
        return Math.max(minKnockback, knockback - (knockback - minKnockback) * frac);
    }

    private void clearWave() {
        currentStage = 0;
        waveOrigin = null;
        waveDirection = null;
        waveHits.clear();
    }

    @Override
    public void onDeath(Hero hero) {
        clearWave();
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        clearWave();
        super.onOwnerLost(hero);
    }
}
