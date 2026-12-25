package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Crossbone's secondary ({@code type: fireworkshot}): armed per its {@code arm_mode}, it spends the
 * largest odd number of Quiver arrows (1, 3, or 5) when fired, as a symmetric straight-line firework fan
 * with deterministic {@code fuse_ticks}, a {@code hit_radius} that detonates a rocket on the first enemy it touches, optional {@code max_hits_per_victim}
 * cap (0 = unlimited), and zero self-damage or self-boost.
 */
public class FireworkShot extends BaseAbility implements ArmedCrossbowShot {
    private static final Vector WORLD_UP = new Vector(0, 1, 0);

    private final double speed;
    private final int fuseTicks;
    private final double spreadDeg;
    private final double blastRadius;
    private final int maxHitsPerVictim;
    private final double hitRadius;
    private final double centerDamage;
    private final double centerKnockback;
    private final ArmMode armMode;
    private final List<Color> fireworkColors;
    private final SoundEffect armSound;
    private final SoundEffect fireSound;
    private final SoundEffect explodeSound;
    private final SoundEffect hitSound;
    private final VisualEffect explodeVisual;

    private CrossboneCrossbow crossbow;
    private boolean armed = false;

    public FireworkShot(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.fuseTicks = Configs.requireInt(this.config, "fuse_ticks");
        this.spreadDeg = Configs.requireDouble(this.config, "spread_deg");
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.maxHitsPerVictim = Configs.requireInt(this.config, "max_hits_per_victim");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.centerDamage = Configs.requireDouble(this.config, "center_damage");
        this.centerKnockback = Configs.requireDouble(this.config, "center_knockback");
        this.armMode = ArmMode.read(this.config);
        this.fireworkColors = parseColors(this.config);
        this.armSound = SoundEffect.optional(this.config, "visuals.arm_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.explodeSound = SoundEffect.optional(this.config, "visuals.explode_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.explodeVisual = VisualEffect.optional(this.config, "visuals.explode_visual");
    }

    private static List<Color> parseColors(ConfigurationSection cfg) {
        List<String> raw = cfg.getStringList("visuals.firework_colors");
        if (raw.isEmpty()) {
            throw new IllegalStateException("FireworkShot requires non-empty visuals.firework_colors list");
        }
        List<Color> parsed = new ArrayList<>(raw.size());
        for (String entry : raw) {
            String[] parts = entry.split(",");
            if (parts.length != 3) {
                throw new IllegalStateException("Invalid RGB firework color '" + entry + "' (expected R,G,B)");
            }
            parsed.add(Color.fromRGB(
                    Integer.parseInt(parts[0].trim()),
                    Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim())));
        }
        return List.copyOf(parsed);
    }

    @Override
    public void initialize(Hero hero) {
        this.crossbow = hero.findAbility(CrossboneCrossbow.class)
                .orElseThrow(() -> new IllegalStateException(
                        "FireworkShot on hero '" + hero.getName() + "' requires a CrossboneCrossbow primary"));
    }

    @Override
    public boolean isArmed() {
        return armed;
    }

    @Override
    public void disarm() {
        armed = false;
        cancelDeferredCooldown();
    }

    @Override
    public ShotKind shotKind() {
        return ShotKind.FIREWORK;
    }

    @Override
    public ArmMode armMode() {
        return armMode;
    }

    @Override
    public int arrowsToCommit(int availableArrows) {
        if (availableArrows <= 0) return -1;
        int capped = Math.min(5, availableArrows);
        return (capped % 2 == 0) ? capped - 1 : capped;
    }

    @Override
    public boolean usesFireworkVisual() {
        return true;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (armed) return false;
        if (crossbow.hasPriorityArmed(hero, this)) return false;
        if (crossbow.getQuiver().getArrows() < 1) {
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.crossbone.no-arrows"));
            return false;
        }
        return true;
    }

    @Override
    public void perform(Hero hero) {
        boolean firesNow = armMode == ArmMode.INSTANT_FIRE;
        if (!firesNow) {
            Armable.disarmOthers(hero, this);
            armSound.play(hero.getController().getLocation(), hero.getController());
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.crossbone.armed",
                    Map.of("ability", getName())));
        }
        armed = true;
        crossbow.onAbilityArmed(hero, this);
    }

    @Override
    public void fireLoaded(Hero hero, CrossboneCrossbow weapon, int shotCount, Vector aim) {
        armed = false;
        resolveCooldown(hero);

        fireSound.play(hero.getController().getLocation(), hero.getController());
        if (!PracticeManager.isWithinPracticeBounds(hero, hero.getController().getEyeLocation())) return;

        Vector forward = aim.clone().normalize();
        Vector right = forward.clone().crossProduct(WORLD_UP);
        if (right.lengthSquared() < 1e-6) {
            right = new Vector(1, 0, 0);
        } else {
            right.normalize();
        }
        Vector upAxis = right.clone().crossProduct(forward).normalize();

        Map<UUID, Integer> volleyHitCounts = new HashMap<>();
        // Centre rocket first: it is the one vanilla fired from the crossbow; the fan pairs are extra.
        launchRocket(hero, weapon, forward, volleyHitCounts, true);
        for (int i = 1; i <= shotCount / 2; i++) {
            double angleRad = Math.toRadians(i * spreadDeg);
            launchRocket(hero, weapon, forward.clone().rotateAroundAxis(upAxis, angleRad), volleyHitCounts, false);
            launchRocket(hero, weapon, forward.clone().rotateAroundAxis(upAxis, -angleRad), volleyHitCounts, false);
        }
    }

    private void launchRocket(Hero hero, CrossboneCrossbow weapon, Vector dir,
                              Map<UUID, Integer> volleyHitCounts, boolean center) {
        weapon.launchTrackedFirework(hero, dir, speed, hitRadius, fw -> {
            FireworkMeta meta = fw.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL)
                    .withColor(fireworkColors)
                    .build());
            meta.setPower(1);
            fw.setFireworkMeta(meta);
            // After the meta: setFireworkMeta re-rolls the fuse at random from the power.
            fw.setTicksToDetonate(fuseTicks);
        }, (h, fw, loc) -> detonateRocket(h, loc, volleyHitCounts, center));
    }

    /** The centre rocket of the fan blasts for {@code center_damage} / {@code center_knockback}; the side ones for {@code damage} / {@code knockback}. */
    private void detonateRocket(Hero hero, Location center, Map<UUID, Integer> volleyHitCounts, boolean centerRocket) {
        explodeSound.play(center, hero.getController());
        explodeVisual.play(center, hero.getSkin().getId());

        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(center, blastRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .onHit(victim -> {
                    UUID vid = victim.getUniqueId();
                    if (maxHitsPerVictim > 0) {
                        int count = volleyHitCounts.getOrDefault(vid, 0);
                        if (count >= maxHitsPerVictim) return;
                        volleyHitCounts.put(vid, count + 1);
                    }
                    Vector away = victim.getBoundingBox().getCenter().subtract(center.toVector());
                    if (away.lengthSquared() < 1e-6) {
                        away = new Vector(0, 1, 0);
                    } else {
                        away.normalize();
                    }
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(centerRocket ? centerDamage : damage)
                            .knockback(centerRocket ? centerKnockback : knockback)
                            .direction(away)
                            .execute();
                })
                .check();
    }

    @Override
    public void onDeath(Hero hero) {
        if (armed) {
            armed = false;
            cancelDeferredCooldown();
        }
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        armed = false;
        super.onOwnerLost(hero);
    }
}
