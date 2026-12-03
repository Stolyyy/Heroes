package me.stolyy.heroes.ability.kit.redpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.ColorParser;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Twin Deagles (PRIMARY deagles form). Two gold deagles alternate firing in parallel lanes
 * offset by {@code lane_offset} to either side of the crosshair. Hitting the same victim with
 * both guns within {@code double_tap_window} triggers a Double Tap for bonus damage and knockback.
 */
@SuppressWarnings("UnstableApiUsage")
public class TwinDeagles extends Hitscan {
    private static final String[] DOUBLE_TAP_QUIPS = {
            "Both barrels. Nailed it.", "Left, right, goodnight.", "Ooh, do that again.",
            "Gold guns. Gold standard.", "That's called style."
    };
    private static final String[] MISS_QUIPS = {
            "Other lane, genius.", "In my defense, I have two guns.", "Warning shots. All of them.",
            "Beside them. BESIDE.", "The left one. Your OTHER left."
    };

    private final double laneOffset;
    private final double laneTan;
    private final long doubleTapWindowMs;
    private final double doubleTapDamageBonus;
    private final double doubleTapKnockbackBonus;
    private final double quipChance;
    private final String raisedTexture;
    private final String loweredTexture;
    private final SoundEffect doubleTapSound;
    private final SoundEffect rightFireSound;
    private final SoundEffect leftFireSound;
    private final boolean aimDot;
    private final boolean activeGlint;
    private final double aimDotRange;
    private final Color rightDotColor;
    private final Color leftDotColor;
    private final Map<String, SoundEffect> killLines = new HashMap<>();
    private final double killLineChance;

    private boolean rightNext = true;
    private boolean firingRight;
    private boolean hitThisShot;
    private boolean doubleTapNow;
    private @Nullable UUID pairVictim;
    private boolean pairRight;
    private long pairAt;
    private int misses;
    private boolean resyncGuns = true;
    private int syncIn;

    public TwinDeagles(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.laneOffset = Configs.requireDouble(this.config, "lane_offset");
        this.laneTan = Math.tan(Math.toRadians(Configs.requireDouble(this.config, "lane_angle_deg")));
        this.doubleTapWindowMs = (long) (Configs.requireDouble(this.config, "double_tap_window") * 1000);
        this.doubleTapDamageBonus = Configs.requireDouble(this.config, "double_tap_damage_bonus");
        this.doubleTapKnockbackBonus = Configs.requireDouble(this.config, "double_tap_knockback_bonus");
        this.quipChance = Configs.requireDouble(this.config, "quip_chance");
        this.raisedTexture = Configs.requireString(this.config, "raised_texture");
        this.loweredTexture = Configs.requireString(this.config, "lowered_texture");
        this.doubleTapSound = SoundEffect.optional(this.config, "visuals.double_tap_sound");
        this.aimDot = Configs.requireBoolean(this.config, "aim_dot");
        this.aimDotRange = Configs.requireDouble(this.config, "aim_dot_range");
        this.rightDotColor = ColorParser.parse(Configs.requireString(this.config, "right_dot_color"));
        this.leftDotColor = ColorParser.parse(Configs.requireString(this.config, "left_dot_color"));
        this.activeGlint = Configs.requireBoolean(this.config, "active_glint");
        this.rightFireSound = SoundEffect.optional(this.config, "visuals.right_fire_sound");
        this.leftFireSound = SoundEffect.optional(this.config, "visuals.left_fire_sound");

        ConfigurationSection lines = this.config.getConfigurationSection("kill_lines");
        if (lines != null) {
            this.killLineChance = Configs.requireDouble(lines, "chance");
            for (String heroName : lines.getKeys(false)) {
                if (!lines.isConfigurationSection(heroName)) continue;
                killLines.put(heroName.toLowerCase(Locale.ROOT), SoundEffect.optional(lines, heroName));
            }
        } else {
            this.killLineChance = 0.0;
        }
    }

    private boolean isSelectedForm(Hero hero) {
        return !(hero.getPrimaryAbility() instanceof ProteanAbility protean)
                || protean.activeForm(hero) == this;
    }

    private static int guns(Hero hero) {
        return NotDeadYet.of(hero).map(NotDeadYet::armsBack).orElse(2);
    }

    @Override
    protected boolean canUse(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return false;
        return !Chimichanga.isEating(hero) && guns(hero) > 0 && super.canUse(hero);
    }

    @Override
    protected ShotParams shotParamsFor(Hero hero) {
        return new ShotParams(null, null, 0.0, firingRight ? rightFireSound : leftFireSound, trailVisual, hitVisual);
    }

    private static Vector right(Location eye) {
        double yaw = Math.toRadians(eye.getYaw());
        return new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
    }

    @Override
    protected Location getStartLocation(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        return eye.add(right(eye).multiply(firingRight ? laneOffset : -laneOffset));
    }

    @Override
    protected Vector getDirection(Location start) {
        Vector dir = super.getDirection(start);
        if (laneTan == 0) return dir;
        return dir.clone().add(right(start).multiply(firingRight ? laneTan : -laneTan)).normalize();
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        boolean bothGuns = guns(hero) >= 2;
        firingRight = !bothGuns || rightNext;
        hitThisShot = false;
        super.fireSingleShot(hero);
        if (!hitThisShot) missed(hero);
        if (bothGuns) rightNext = !rightNext;
        syncGuns(hero);
    }

    @Override
    protected void onBeforeImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (cause != ImpactCause.HIT || victim == null) return;
        hitThisShot = true;
        misses = 0;
        long now = System.currentTimeMillis();
        doubleTapNow = victim.getUniqueId().equals(pairVictim)
                && pairRight != firingRight
                && now - pairAt <= doubleTapWindowMs;
        if (doubleTapNow) {
            pairVictim = null;
        } else {
            pairVictim = victim.getUniqueId();
            pairRight = firingRight;
            pairAt = now;
        }
    }

    @Override
    protected double calcDamage(Hero hero, LivingEntity victim) {
        double base = super.calcDamage(hero, victim);
        return doubleTapNow ? base + doubleTapDamageBonus : base;
    }

    @Override
    protected double calcKnockback(Hero hero, LivingEntity victim) {
        double base = super.calcKnockback(hero, victim);
        return doubleTapNow ? base + doubleTapKnockbackBonus : base;
    }

    @Override
    protected SoundEffect hitSoundFor(Hero attacker, LivingEntity victim, Location hitLoc) {
        return doubleTapNow ? doubleTapSound : super.hitSoundFor(attacker, victim, hitLoc);
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (doubleTapNow && victim != null) {
            goldX(hero, victim);
            quip(hero, DOUBLE_TAP_QUIPS, NamedTextColor.GOLD);
        }
        doubleTapNow = false;
    }

    private void missed(Hero hero) {
        pairVictim = null;
        if (++misses >= 2) {
            quip(hero, MISS_QUIPS, NamedTextColor.RED);
            misses = 0;
        }
    }

    private void goldX(Hero hero, LivingEntity victim) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        World world = victim.getWorld();
        Location center = victim.getLocation().add(0, victim.getHeight() * 0.55, 0);
        Vector side = right(c.getEyeLocation());
        Vector up = new Vector(0, 1, 0);
        for (double t = -0.6; t <= 0.6001; t += 0.1) {
            world.spawnParticle(Particle.DUST,
                    center.clone().add(side.clone().multiply(t)).add(up.clone().multiply(t)),
                    1, 0, 0, 0, 0, RedpoolVfx.GOLD);
            world.spawnParticle(Particle.DUST,
                    center.clone().add(side.clone().multiply(t)).add(up.clone().multiply(-t)),
                    1, 0, 0, 0, 0, RedpoolVfx.GOLD);
        }
        world.spawnParticle(Particle.CRIT, center, 14, 0.25, 0.3, 0.25, 0.35);
        world.spawnParticle(Particle.WAX_ON, center, 8, 0.3, 0.35, 0.3, 0.5);
    }

    private void quip(Hero hero, String[] lines, NamedTextColor color) {
        if (ThreadLocalRandom.current().nextDouble() >= quipChance) return;
        Controller c = hero.getController();
        if (c == null) return;
        c.sendActionBar(Component.text(lines[ThreadLocalRandom.current().nextInt(lines.length)], color));
    }

    @Override
    public void onKill(Hero hero, LivingEntity victim) {
        super.onKill(hero, victim);
        if (killLines.isEmpty() || victim == null) return;
        Hero victimHero = HeroManager.getHero(victim);
        if (victimHero == null || victimHero.getName() == null) return;
        SoundEffect line = killLines.getOrDefault(
                victimHero.getName().toLowerCase(Locale.ROOT),
                killLines.get("default"));
        if (line == null || ThreadLocalRandom.current().nextDouble() >= killLineChance) return;
        Controller c = hero.getController();
        if (c != null) line.play(c.getLocation(), c);
    }

    /** Updates main-hand and off-hand deagle raised/lowered models and active-gun glint. */
    void syncGuns(Hero hero) {
        Controller c = hero.getController();
        int available = guns(hero);
        if (c == null || c.getEntity() == null || hero.isRespawning() || available == 0) return;
        if (available < 2) rightNext = true;

        CosmeticManager.setHeldModel(hero, rightNext ? raisedTexture : loweredTexture);
        ItemStack right = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (right != null && !right.getType().isAir()) {
            right.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, activeGlint && rightNext);
        }
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq == null) return;
        if (available < 2) {
            eq.setItemInOffHand(null);
        } else {
            eq.setItemInOffHand(leftGun(hero, rightNext ? loweredTexture : raisedTexture, activeGlint && !rightNext));
        }
    }

    private ItemStack leftGun(Hero hero, String texture, boolean glint) {
        return ItemBuilder.from(Material.STICK)
                .name(Component.text("Left Deagle"))
                .unbreakable(true)
                .enchantGlint(glint)
                .modelData(hero.getName(), texture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    void resync() {
        resyncGuns = true;
    }

    /** Traces the active gun's lane and displays a private dot at its impact point (non-clobbering). */
    private void showAimDot(Hero hero) {
        if (!aimDot) return;
        Controller c = hero.getController();
        if (c == null || !(c.getEntity() instanceof Player player) || !c.isPlayer()) return;
        if (hero.isRespawning() || guns(hero) == 0 || Chimichanga.isEating(hero)) return;

        boolean previous = firingRight;
        firingRight = guns(hero) < 2 || rightNext;
        Location start = getStartLocation(hero);
        Vector dir = getDirection(start).normalize();
        firingRight = previous;

        double reach = PracticeManager.clampPracticeRange(hero, start, dir, aimDotRange);
        if (reach <= 0) return;

        RayTraceResult hit = player.getWorld().rayTrace(start, dir, reach, FluidCollisionMode.NEVER, true,
                Math.max(0.05, radius),
                e -> e instanceof LivingEntity le
                        && !le.getUniqueId().equals(player.getUniqueId())
                        && Hitbox.isAlive(le)
                        && GameManager.canTarget(player, le)
                        && PracticeManager.isWithinPracticeBounds(hero, le.getLocation()));
        if (hit == null) return;

        double distance = hit.getHitPosition().distance(start.toVector());
        Location at = hit.getHitPosition().toLocation(player.getWorld()).subtract(dir.clone().multiply(0.08));
        if (!PracticeManager.isWithinPracticeBounds(hero, at)) return;

        float size = (float) Math.max(0.5, Math.min(3.5, 0.45 + distance * 0.045));
        Color color = (guns(hero) < 2 || rightNext) ? rightDotColor : leftDotColor;
        if (hit.getHitEntity() != null) {
            spawnPrivateDot(player, at, color, Math.min(4.0f, size * 1.6f));
            spawnPrivateDot(player, at, Color.WHITE, size * 0.6f);
        } else {
            spawnPrivateDot(player, at, color, size);
        }
    }

    private static void spawnPrivateDot(Player viewer, Location at, Color color, float size) {
        new com.destroystokyo.paper.ParticleBuilder(Particle.DUST)
                .location(at)
                .count(1)
                .data(new Particle.DustOptions(color, size))
                .receivers(viewer)
                .force(true)
                .spawn();
    }

    @Override
    protected void onRangedTick(Hero hero) {
        if (!isSelectedForm(hero)) return;
        showAimDot(hero);
        if (--syncIn > 0 && !resyncGuns) return;
        syncIn = 10;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning() || guns(hero) == 0) return;
        EntityEquipment eq = self.getEquipment();
        if (resyncGuns || (eq != null && guns(hero) >= 2 && eq.getItemInOffHand().getType() != Material.STICK)) {
            resyncGuns = false;
            syncGuns(hero);
        }
    }

    @Override
    public void onFormDeselected(Hero hero) {
        pairVictim = null;
        misses = 0;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        rightNext = true;
        pairVictim = null;
        misses = 0;
        resyncGuns = true;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        pairVictim = null;
        misses = 0;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        EntityEquipment eq = self != null ? self.getEquipment() : null;
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) {
            eq.setItemInOffHand(null);
        }
    }
}
