package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Charkole 2's ultimate ({@code type: flamepillar}): arm with 3, right-click up to
 * {@code max_pillars} times to place fiery anchor points, then right-click once more (or press 3
 * early once at least one anchor is placed) to launch all placed flame pillars simultaneously in
 * your look direction.
 */
public class FlamePillar extends BaseAbility {
    private final int maxPillars;
    private final int armDurationTicks;
    private final double placeRange;
    private final double pillarRange;
    private final double pillarSpeed;
    private final double pillarRadius;
    private final boolean piercesPlayers;
    private final boolean piercesWalls;
    private final int anchorVisualInterval;
    private final int postFirePrimaryLockoutTicks;

    private final SoundEffect armSound;
    private final SoundEffect placeSound;
    private final SoundEffect fireSound;
    private final SoundEffect hitSound;
    private final VisualEffect anchorVisual;
    private final VisualEffect pillarVisual;
    private final VisualEffect hitVisual;

    private boolean armed = false;
    private int armTicksLeft = 0;
    private int anchorVisualCounter = 0;
    private final List<Location> anchors = new ArrayList<>();
    private final List<ActivePillar> activePillars = new ArrayList<>();

    public FlamePillar(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException("FlamePillar requires cooldown_starts: RESOLVE");
        }
        this.maxPillars = Configs.requireInt(this.config, "max_pillars");
        this.armDurationTicks = (int) Math.round(Configs.requireDouble(this.config, "arm_duration") * Heroes.TICKS_PER_SECOND);
        this.placeRange = Configs.requireDouble(this.config, "place_range");
        this.pillarRange = Configs.requireDouble(this.config, "pillar_range");
        this.pillarSpeed = Configs.requireDouble(this.config, "pillar_speed");
        this.pillarRadius = Configs.requireDouble(this.config, "pillar_radius");
        this.piercesPlayers = Configs.requireBoolean(this.config, "pierces_players");
        this.piercesWalls = Configs.requireBoolean(this.config, "pierces_walls");
        this.anchorVisualInterval = Configs.requireInt(this.config, "visuals.anchor_interval_ticks");
        this.postFirePrimaryLockoutTicks = Configs.requireInt(this.config, "post_fire_primary_lockout_ticks");
        if (maxPillars <= 0 || armDurationTicks <= 0 || pillarSpeed <= 0 || pillarRange <= 0) {
            throw new IllegalStateException("FlamePillar requires positive max_pillars, arm_duration, pillar_speed, and pillar_range");
        }

        this.armSound = SoundEffect.optional(this.config, "visuals.arm_sound");
        this.placeSound = SoundEffect.optional(this.config, "visuals.place_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.anchorVisual = VisualEffect.optional(this.config, "visuals.anchor_visual");
        this.pillarVisual = VisualEffect.optional(this.config, "visuals.pillar_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    @Override
    public boolean isIndependent() {
        return !activePillars.isEmpty();
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !armed && super.canUse(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return armed && !anchors.isEmpty();
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (!armed || anchors.isEmpty()) return false;
        fireAll(hero);
        return true;
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        armTicksLeft = armDurationTicks;
        anchorVisualCounter = 0;
        anchors.clear();
        hero.setPrimaryOverride(() -> onPrimaryClick(hero));
        armSound.play(hero.getController().getLocation(), hero.getController());
        sendActionBar(hero);
    }

    private void onPrimaryClick(Hero hero) {
        if (!armed) return;
        if (anchors.size() < maxPillars) {
            Location anchor = resolveAnchorLocation(hero);
            anchors.add(anchor);
            placeSound.play(anchor, hero.getController());
            anchorVisual.play(anchor, new Vector(0, 1, 0), hero.getSkin().getId());
            hero.setPrimaryOverride(() -> onPrimaryClick(hero));
            sendActionBar(hero);
            return;
        }
        fireAll(hero);
    }

    private Location resolveAnchorLocation(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        double effectiveRange = PracticeManager.clampPracticeRange(hero, eye, dir, placeRange);
        if (effectiveRange <= 0) return eye.clone();
        RayTraceResult wall = WallDetection.rayTraceBlock(eye, dir, effectiveRange);
        if (wall != null && wall.getHitBlock() != null) {
            Location hit = wall.getHitPosition().toLocation(eye.getWorld());
            return hit.subtract(dir.clone().multiply(0.35));
        }
        return eye.clone().add(dir.clone().multiply(effectiveRange));
    }

    private void fireAll(Hero hero) {
        armed = false;
        hero.clearPrimaryOverride();
        if (postFirePrimaryLockoutTicks > 0) {
            hero.suppressPrimary(postFirePrimaryLockoutTicks);
        }
        Vector direction = hero.getController().getEyeLocation().getDirection().normalize();
        for (Location anchor : anchors) {
            activePillars.add(new ActivePillar(hero, anchor.clone(), direction.clone()));
            fireSound.play(anchor, hero.getController());
        }
        anchors.clear();
        resolveCooldown(hero);
    }

    private void sendActionBar(Hero hero) {
        if (hero.getController() == null) return;
        String key = anchors.size() < maxPillars
                ? "ability.charkole.pillar-place"
                : "ability.charkole.pillar-ready";
        double seconds = Math.max(0.0, armTicksLeft / (double) Heroes.TICKS_PER_SECOND);
        hero.getController().sendActionBar(GameConfigManager.getMessage(key,
                Map.of("placed", String.valueOf(anchors.size()),
                        "max", String.valueOf(maxPillars),
                        "seconds", String.format("%.1f", seconds))));
    }

    @Override
    protected void onTick(Hero hero) {
        if (armed) {
            if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null) {
                disarm(hero, true);
            } else {
                armTicksLeft--;
                if (++anchorVisualCounter >= anchorVisualInterval) {
                    anchorVisualCounter = 0;
                    String skinId = hero.getSkin().getId();
                    for (Location anchor : anchors) {
                        anchorVisual.play(anchor, new Vector(0, 1, 0), skinId);
                    }
                }
                sendActionBar(hero);
                if (armTicksLeft <= 0) {
                    if (!anchors.isEmpty()) {
                        fireAll(hero);
                    } else {
                        disarm(hero, true);
                    }
                }
            }
        }

        if (!activePillars.isEmpty()) {
            for (ActivePillar pillar : new ArrayList<>(activePillars)) {
                if (pillar.tick()) {
                    activePillars.remove(pillar);
                }
            }
        }
    }

    private void disarm(Hero hero, boolean spendCooldown) {
        armed = false;
        anchors.clear();
        hero.clearPrimaryOverride();
        if (spendCooldown) {
            resolveCooldown(hero);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        disarm(hero, false);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        disarm(hero, false);
        activePillars.clear();
    }

    private final class ActivePillar {
        private final Hero hero;
        private final Location current;
        private final Vector direction;
        private final Map<UUID, Long> hitHistory = new HashMap<>();
        private double distanceTravelled = 0.0;

        ActivePillar(Hero hero, Location start, Vector direction) {
            this.hero = hero;
            this.current = start;
            this.direction = direction;
        }

        boolean tick() {
            double remaining = pillarRange - distanceTravelled;
            if (remaining <= 0) return true;
            double step = Math.min(pillarSpeed, remaining);

            if (!piercesWalls) {
                RayTraceResult wall = WallDetection.rayTraceBlock(current, direction, step);
                if (wall != null && wall.getHitBlock() != null) {
                    Location hitLoc = wall.getHitPosition().toLocation(current.getWorld());
                    sweepSegment(current, hitLoc);
                    return true;
                }
            }

            Location next = current.clone().add(direction.clone().multiply(step));
            if (!PracticeManager.isWithinPracticeBounds(hero, next)) {
                return true;
            }
            boolean stopped = sweepSegment(current, next);
            current.set(next.getX(), next.getY(), next.getZ());
            distanceTravelled += step;
            return stopped || distanceTravelled >= pillarRange;
        }

        private boolean sweepSegment(Location from, Location to) {
            pillarVisual.play(to, direction, pillarRadius, hero.getSkin().getId());
            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            if (self == null) return false;
            boolean[] hitAny = { false };
            Hitbox.cylinder(from, direction, pillarRadius, from.distance(to))
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(!piercesWalls)
                    .pierce(piercesPlayers)
                    .shareHitHistory(hitHistory)
                    .onHit((victim, loc) -> {
                        if (hit(hero, victim)
                                .damage(calcDamage(hero, victim))
                                .knockback(calcKnockback(hero, victim))
                                .direction(direction)
                                .execute()) {
                            hitAny[0] = true;
                            hitSound.play(victim.getEyeLocation(), hero.getController());
                            hitVisual.play(victim.getEyeLocation(), direction, hero.getSkin().getId());
                        }
                    })
                    .check();
            return !piercesPlayers && hitAny[0];
        }
    }
}
