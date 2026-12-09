package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Railgunner's passive ({@code type: volatilesatchel}): shooting any of your own live
 * {@link Satchel} charges (mid-air, terrain-stuck, or attached to a player) with the Railgun
 * triggers an overcharged rail explosion.
 */
public class VolatileSatchel extends BaseAbility {
    private final double railHitRadius;
    private final boolean piercesWalls;
    private final SoundEffect blastSound;
    private final SoundEffect hitSound;
    private final VisualEffect blastVisual;

    public VolatileSatchel(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.railHitRadius = Configs.requireDouble(this.config, "rail_hit_radius");
        this.piercesWalls = Configs.requireBoolean(this.config, "pierces_walls");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.blastVisual = VisualEffect.optional(this.config, "visuals.blast_visual");
    }

    void tryDetonateOnRay(Hero hero, Location segStart, Location segEnd) {
        Satchel satchel = hero.findAbility(Satchel.class).orElse(null);
        if (satchel == null) return;
        Location hitLoc = satchel.consumeHitBySegment(segStart, segEnd, railHitRadius);
        if (hitLoc == null) return;
        detonateOvercharged(hero, hitLoc);
    }

    private void detonateOvercharged(Hero hero, Location center) {
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        if (arena != null && !arena.contains(center)) return;

        blastSound.play(center, hero.getController());
        double visRadius = arena != null ? Math.min(radius, arena.maxRadiusInsideXZ(center)) : radius;
        blastVisual.play(center, new Vector(0, 1, 0), visRadius, hero.getSkin().getId());

        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        if (self == null) return;

        Hitbox.sphere(center, radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> arena == null || arena.contains(v.getLocation()))
                .checkWalls(!piercesWalls)
                .onHit(victim -> {
                    if (hit(hero, victim)
                            .damage(calcDamage(hero, victim))
                            .knockback(calcKnockback(hero, victim))
                            .fromLocation(center)
                            .execute()) {
                        hitSound.play(victim.getEyeLocation(), hero.getController());
                    }
                })
                .check();
    }

    @Override
    public void perform(Hero hero) {}
}
