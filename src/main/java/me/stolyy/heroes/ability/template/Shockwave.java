package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.CraterEffect;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;

/**
 * Directional ground shockwave template sweeping consecutive column checks and optional rising
 * floor block displays. Optional {@code visuals.impact_visual} plays once at the full radius when
 * it fires, and optional {@code visuals.crater} ({@link CraterEffect}) draws an impact crater of
 * that radius, for landings that should read as a crater rather than a travelling wave.
 */
public class Shockwave extends BaseAbility {
    protected double height;
    protected boolean piercesWalls;
    protected boolean showBlockWave;
    
    protected SoundEffect activationSound, hitSound;
    protected VisualEffect waveVisual, hitVisual, impactVisual;
    protected @Nullable CraterEffect crater;

    public Shockwave(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    public Shockwave(ConfigurationSection config, HeroSkin skin, AbilityType explicitType) {
        super(config, skin, explicitType);
        this.height = Configs.orTemplate(this.config, "height", "shockwave.height");
        this.piercesWalls = Configs.orTemplateBoolean(this.config, "pierces_walls", "shockwave.pierces_walls");
        this.showBlockWave = Configs.orTemplateBoolean(this.config, "show_block_wave", "shockwave.show_block_wave");

        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");

        this.waveVisual = VisualEffect.optional(this.config, "visuals.wave_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
        this.impactVisual = VisualEffect.optional(this.config, "visuals.impact_visual");
        this.crater = CraterEffect.optional(this.config, "visuals.crater");
    }

    @Override
    public void perform(Hero hero) {
        perform(hero, null);
    }

    public void perform(Hero hero, @Nullable Map<UUID, Long> sharedHitHistory) {
        Location center = hero.getController().getLocation();
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        if (arena != null && !arena.contains(center)) return;

        activationSound.play(center, hero.getController());
        double visualRadius = arena != null ? Math.min(radius, arena.maxRadiusInsideXZ(center)) : radius;
        impactVisual.play(center, new Vector(0, 1, 0), visualRadius, hero.getSkin().getId());
        if (crater != null) {
            crater.play(center, radius, loc -> arena == null || arena.contains(loc));
        }
        new ShockwaveTask(hero, center, arena, sharedHitHistory).runTaskTimer(Heroes.getInstance(), 0, 1);
    }

    private class ShockwaveTask extends BukkitRunnable {
        private final Hero hero;
        private final Location center;
        private final @Nullable PracticeArena arena;
        private double currentRadius = 0;
        private final double expansionPerTick = radius / 5.0;
        private final Hitbox hitbox;

        public ShockwaveTask(Hero hero, Location center, @Nullable PracticeArena arena,
                             @Nullable Map<UUID, Long> sharedHitHistory) {
            this.hero = hero;
            this.center = center;
            this.arena = arena;
            this.hitbox = Hitbox.cylinder(center, new Vector(0, 1, 0), radius, height)
                    .exclude(hero.getController().getEntity())
                    .excludeTeammates(hero.getController().getEntity())
                    .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                    .checkWalls(!piercesWalls)
                    .onHit((victim) -> onHit(hero, victim, center));
            if (sharedHitHistory != null) {
                this.hitbox.shareHitHistory(sharedHitHistory);
            } else {
                this.hitbox.trackHits();
            }
        }

        @Override
        public void run() {
            if (currentRadius >= radius) {
                cancel();
                return;
            }
            currentRadius += expansionPerTick;
            hitbox.check();

            double visualRadius = arena != null
                    ? Math.min(currentRadius, arena.maxRadiusInsideXZ(center))
                    : currentRadius;
            if (visualRadius > 0) {
                waveVisual.play(center, new Vector(0, 1, 0), visualRadius, hero.getSkin().getId());
            }

            if (showBlockWave) {
                spawnBlockWave(currentRadius);
            }
        }

        private void spawnBlockWave(double r) {
            int points = (int) (r * 8);
            for (int i = 0; i < points; i++) {
                double angle = (2 * Math.PI / points) * i;
                double x = center.getX() + Math.cos(angle) * r;
                double z = center.getZ() + Math.sin(angle) * r;
                if (arena != null && !arena.contains(new Location(center.getWorld(), x, center.getY(), z))) {
                    continue;
                }
                Location loc = new Location(center.getWorld(), x, center.getY() - 1, z);
                BlockDisplayBuilder.riseAndFall(loc, 1.0f, 5);
            }
        }
    }

    protected void applyInteraction(Hero hero, LivingEntity victim, Location center) {
        Interactions.InteractionBuilder interaction = hit(hero, victim);
        double dmg = calcDamage(hero, victim);
        double kb = calcKnockback(hero, victim);
        interaction.damage(dmg).knockback(kb).execute();
    }

    protected void onHit(Hero hero, LivingEntity victim, Location center) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hitVisual.play(victim.getEyeLocation());
        applyInteraction(hero, victim, center);
    }
}