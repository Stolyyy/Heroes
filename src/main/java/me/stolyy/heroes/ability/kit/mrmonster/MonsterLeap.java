package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.LeapSlam;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.CraterEffect;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mr. Monster's primary ({@code type: monsterleap}, Rampage): one {@link LeapSlam} cycle. While he
 * rises, a sphere of {@code rise_hit.radius} travels with him and carries each enemy it touches
 * along his launch velocity. On descent, contacting an enemy in midair stops the descent
 * immediately, pops the slam AoE there, and gives Mr. Monster an upward bounce. Ground landings
 * pop the AoE with a crater visual and leave a {@link SeismicEcho} fracture. Victims hit by the
 * descent contact are never double-hit by the AoE, and the AoE drives victims toward the ground
 * at a fixed angle along the descent heading. Sneaking at the press performs an angular quick-pop
 * leap without descent.
 */
public class MonsterLeap extends LeapSlam {
    private final double riseRadius;
    private final double riseDamage;
    private final double sneakLaunchHorizontalStrength;
    private final double sneakLaunchVerticalStrength;
    private final double contactBounceY;

    private final double aoeRadius;
    private final double aoeDamage;
    private final double aoeKnockback;
    private final double aoeKbAngleDeg;
    private final boolean aoePiercesWalls;
    private final SoundEffect aoeSound;
    private final SoundEffect aoeHitSound;
    private final VisualEffect aoeImpactVisual;
    private final @Nullable CraterEffect aoeCrater;

    private final Map<UUID, Long> riseHitHistory = new HashMap<>();
    private Vector carryVelocity = new Vector();
    private boolean launchOnly = false;

    public MonsterLeap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.riseRadius = Configs.requireDouble(this.config, "rise_hit.radius");
        this.riseDamage = Configs.requireDouble(this.config, "rise_hit.damage");
        this.sneakLaunchHorizontalStrength = Configs.requireDouble(this.config, "sneak_launch_horizontal_strength");
        this.sneakLaunchVerticalStrength = Configs.requireDouble(this.config, "sneak_launch_vertical_strength");
        this.contactBounceY = Configs.requireDouble(this.config, "contact_bounce_y");

        ConfigurationSection aoeSec = Configs.requireSection(this.config, "aoe");
        this.aoeRadius = Configs.requireDouble(aoeSec, "radius");
        this.aoeDamage = Configs.requireDouble(aoeSec, "damage");
        this.aoeKnockback = Configs.requireDouble(aoeSec, "knockback");
        this.aoeKbAngleDeg = Configs.requireDouble(aoeSec, "kb_angle_deg");
        this.aoePiercesWalls = Configs.requireBoolean(aoeSec, "pierces_walls");
        this.aoeSound = SoundEffect.optional(aoeSec, "visuals.activation_sound");
        this.aoeHitSound = SoundEffect.optional(aoeSec, "visuals.hit_sound");
        this.aoeImpactVisual = VisualEffect.optional(aoeSec, "visuals.impact_visual");
        this.aoeCrater = CraterEffect.optional(aoeSec, "visuals.crater");
    }

    @Override
    protected boolean usesCustomLanding() {
        return true;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isActive() && super.canUse(hero);
    }

    @Override
    protected void onLeapStart(Hero hero) {
        launchOnly = hero.getController().isSneaking();
        riseHitHistory.clear();
    }

    @Override
    protected Vector resolveLaunchVelocity(Hero hero, Vector aimDirection) {
        if (launchOnly) {
            Vector horiz = aimDirection.clone().setY(0);
            if (horiz.lengthSquared() < 1e-6) {
                horiz = new Vector(1, 0, 0);
            } else {
                horiz.normalize();
            }
            Vector quickPop = horiz.multiply(sneakLaunchHorizontalStrength);
            quickPop.setY(sneakLaunchVerticalStrength);
            return quickPop;
        }
        return super.resolveLaunchVelocity(hero, aimDirection);
    }

    @Override
    protected void onLaunch(Hero hero, Vector launchVelocity) {
        carryVelocity = launchVelocity;
    }

    @Override
    protected void onRiseTick(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(hero.getController().getCenter(), riseRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareHitHistory(riseHitHistory)
                .onHit((victim, loc) -> onRiseHit(hero, victim))
                .check();
    }

    private void onRiseHit(Hero hero, LivingEntity victim) {
        playHitFeedback(hero, victim);
        // Magnitude KB_DIVISOR along the raw launch velocity comes out as exactly that velocity.
        hit(hero, victim)
                .damage(riseDamage)
                .knockback(Interactions.KB_DIVISOR)
                .direction(carryVelocity.clone())
                .processDirection(false)
                .staticKnockback()
                .useDealtMultiplier(false)
                .execute();
    }

    @Override
    protected boolean onDescentHitCustom(Hero hero, LivingEntity victim, Vector descentDirection,
                                         Map<UUID, Long> descentHits) {
        playHitFeedback(hero, victim);
        Vector horiz = horizontalDir(descentDirection);
        hit(hero, victim)
                .damage(damage)
                .knockback(knockback)
                .direction(horiz)
                .pitch(aoeKbAngleDeg)
                .execute();

        // Pop the AoE at the contact point, skipping anyone already hit by the descent itself.
        Location popCenter = hero.getController().getCenter();
        popSlamAoe(hero, popCenter, descentDirection, descentHits, false);

        // Give Mr. Monster a small upward pop-up boost and stop the descent immediately.
        Vector bounce = hero.getController().getVelocity().multiply(0.35);
        bounce.setY(contactBounceY);
        hero.getController().setVelocity(bounce);

        finishLeapEarly(hero);
        return true;
    }

    @Override
    protected void onCustomLanding(Hero hero, Location landingLoc, Vector descentDirection,
                                   Map<UUID, Long> descentHits) {
        popSlamAoe(hero, landingLoc, descentDirection, descentHits, true);
        hero.findAbility(SeismicEcho.class).ifPresent(echo -> echo.plantFracture(hero, landingLoc));
    }

    private void popSlamAoe(Hero hero, Location center, Vector descentDirection,
                            Map<UUID, Long> excludedHits, boolean playCrater) {
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        if (arena != null && !arena.contains(center)) return;

        aoeSound.play(center, hero.getController());
        double visualRadius = arena != null ? Math.min(aoeRadius, arena.maxRadiusInsideXZ(center)) : aoeRadius;
        aoeImpactVisual.play(center, new Vector(0, 1, 0), visualRadius, hero.getSkin().getId());
        if (playCrater && aoeCrater != null) {
            aoeCrater.play(center, aoeRadius, loc -> arena == null || arena.contains(loc));
        }

        LivingEntity self = hero.getController().getEntity();
        Vector kbDir = horizontalDir(descentDirection);
        Map<UUID, Long> hitHistory = new HashMap<>(excludedHits);

        Hitbox.sphere(center, aoeRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                .checkWalls(!aoePiercesWalls)
                .shareHitHistory(hitHistory)
                .onHit(victim -> {
                    aoeHitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(aoeDamage)
                            .knockback(aoeKnockback)
                            .direction(kbDir)
                            .pitch(aoeKbAngleDeg)
                            .execute();
                })
                .check();
    }

    private static Vector horizontalDir(Vector descentDirection) {
        Vector h = descentDirection.clone().setY(0);
        if (h.lengthSquared() < 1e-6) {
            return new Vector(1, 0, 0);
        }
        return h.normalize();
    }

    @Override
    protected boolean skipsDescent(Hero hero) {
        return launchOnly;
    }

    @Override
    protected void onLeapEnd(Hero hero) {
        riseHitHistory.clear();
        launchOnly = false;
    }
}
