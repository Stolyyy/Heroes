package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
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

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Twin Deagles (PRIMARY). Two gold deagles take turns: right, left, right... The gun that fires next is the
 * raised one ({@code raised_texture}; the other shows {@code lowered_texture}) - main hand is the right gun,
 * off hand the left - and its bullet travels in its own lane, {@code lane_offset} blocks to that side of the
 * crosshair and parallel to it ({@code lane_angle_deg} also bends it outward). With a thin {@code radius},
 * aiming straight at someone misses: you aim beside them, the opposite way to the raised gun.
 *
 * <p><b>Double Tap</b>: hit the same enemy with one gun and then the other within {@code double_tap_window}
 * and the second bullet does {@code double_tap_damage_bonus} extra damage and {@code double_tap_knockback_bonus}
 * more knockback, with a gold X where it lands. A Double Tap uses up its pair; a miss breaks a pair.
 * Deadpool comments now and then ({@code quip_chance}).
 *
 * <p>Telling the guns apart: the gun that fires next also glints ({@code active_glint}), and each gun has its
 * own shot sound ({@code visuals.right_fire_sound} / {@code left_fire_sound}).
 *
 * <p><b>Aim dot</b> ({@code aim_dot}): every tick the raised gun's lane is traced (out to {@code aim_dot_range})
 * and a dot that only Deadpool sees sits where its bullet would land - {@code right_dot_color} for the right
 * gun, {@code left_dot_color} for the left; it swells with a white core when it's on an enemy. The lanes are
 * parallel to the crosshair, so a fixed mark on the screen can't show where it lands; the dot can.
 *
 * <p><b>Side arrow</b> ({@code aim_arrow}): a small arrow beside the crosshair, on the side the next shot goes, in
 * that gun's color; {@code aim_arrow_padding} spaces (4 screen units each) push it out. It's sent as a subtitle (the only text that sits
 * by the crosshair) using the pack's {@code deadpool_hud} font, whose glyphs are lifted up level with the crosshair.
 */
public class TwinDeagles extends Hitscan {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 200, 40), 1.1f);
    /** Hero4Pack's font/deadpool_hud.json:  right arrow,  left arrow, raised to crosshair height. */
    private static final net.kyori.adventure.key.Key HUD_FONT = net.kyori.adventure.key.Key.key("minecraft", "deadpool_hud");
    private static final net.kyori.adventure.key.Key DEFAULT_FONT = net.kyori.adventure.key.Key.key("minecraft", "default");
    private static final String[] DOUBLE_TAP_QUIPS = {
            "Both barrels. Nailed it.", "Left, right, goodnight.", "Ooh, do that again.",
            "Gold guns. Gold standard.", "That's called style."};
    private static final String[] MISS_QUIPS = {
            "Other lane, genius.", "In my defense, I have two guns.", "Warning shots. All of them.",
            "Beside them. BESIDE.", "The left one. Your OTHER left."};

    private final double laneOffset, laneTan;
    private final long doubleTapWindowMs;
    private final double doubleTapDamageBonus, doubleTapKnockbackBonus, quipChance;
    private final String raisedTexture, loweredTexture;
    private final SoundEffect doubleTapSound, rightFireSound, leftFireSound;
    private final boolean aimDot, activeGlint;
    private final double aimDotRange;
    private final Color rightDotColor, leftDotColor;
    private final boolean aimArrow;
    private final int arrowPadding;
    private Boolean arrowShownRight; // which arrow is up (null = none)
    private int arrowRefresh;

    private boolean rightNext = true; // the gun that fires next
    private boolean firingRight;      // the gun firing right now
    private boolean hitThisShot;
    private boolean doubleTapNow;
    private @Nullable UUID pairVictim; // first half of a Double Tap waiting for the other gun
    private boolean pairRight;
    private long pairAt;
    private int misses;
    private boolean resyncGuns = true;
    private int syncIn;
    private int oneArmLeft; // Bag of Tricks' Arm Rocket: ticks left with only the right gun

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
        this.rightDotColor = parseColor(Configs.requireString(this.config, "right_dot_color"));
        this.leftDotColor = parseColor(Configs.requireString(this.config, "left_dot_color"));
        this.aimArrow = Configs.requireBoolean(this.config, "aim_arrow");
        this.arrowPadding = Math.max(0, Configs.requireInt(this.config, "aim_arrow_padding"));
        this.activeGlint = Configs.requireBoolean(this.config, "active_glint");
        this.rightFireSound = SoundEffect.optional(this.config, "visuals.right_fire_sound");
        this.leftFireSound = SoundEffect.optional(this.config, "visuals.left_fire_sound");
        ConfigurationSection lines = this.config.getConfigurationSection("kill_lines");
        if (lines != null) {
            for (String heroName : lines.getKeys(false)) {
                if (!lines.isConfigurationSection(heroName)) continue; // "chance" etc.
                killLines.put(heroName.toLowerCase(java.util.Locale.ROOT), SoundEffect.optional(lines, heroName));
            }
        }
        this.killLineChance = lines != null ? lines.getDouble("chance", 1.0) : 0.0;
        this.katanaDash = this.config.isConfigurationSection("katana_dash")
                ? new KatanaDash(Configs.requireSection(this.config, "katana_dash"), skin) : null;
    }

    /** Redpool's primary with the katanas out (null for a kit without the stance). */
    private final @Nullable KatanaDash katanaDash;

    private boolean katanaStance(Hero hero) {
        return katanaDash != null && RedpoolStance.katanas(hero);
    }

    /** With the katanas out, right-click is the Double Dash instead (it keeps its own cooldown). */
    @Override
    protected boolean canRecast(Hero hero) {
        return katanaStance(hero);
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false)) return false;
        return katanaDash.execute(hero);
    }

    @Override
    public me.stolyy.heroes.ability.Cooldown getDisplayCooldown(Hero hero) {
        return katanaStance(hero) ? katanaDash.getCooldownObject() : super.getDisplayCooldown(hero);
    }

    @Override
    public List<me.stolyy.heroes.ability.Cooldown> getAllCooldowns() {
        if (katanaDash == null) return super.getAllCooldowns();
        List<me.stolyy.heroes.ability.Cooldown> all = new java.util.ArrayList<>(super.getAllCooldowns());
        all.addAll(katanaDash.getAllCooldowns());
        return all;
    }

    private void shotForGrenades(Hero hero, Location start, Vector dir) {
        hero.findAbility(RedpoolSecondary.class).ifPresent(s -> s.shotFired(hero, start, dir, range));
    }

    /** kill_lines: hero name (lowercase) -> his line when he kills that hero. Lives here since the guns are always in the kit. */
    private final java.util.Map<String, SoundEffect> killLines = new java.util.HashMap<>();
    private final double killLineChance;

    @Override
    public void onKill(Hero hero, LivingEntity victim) {
        super.onKill(hero, victim);
        if (killLines.isEmpty() || victim == null) return;
        Hero victimHero = me.stolyy.heroes.hero.HeroManager.getHero(victim);
        if (victimHero == null || victimHero.getName() == null) return;
        SoundEffect line = killLines.getOrDefault(victimHero.getName().toLowerCase(java.util.Locale.ROOT), killLines.get("default"));
        if (line == null || ThreadLocalRandom.current().nextDouble() >= killLineChance) return;
        Controller c = hero.getController();
        if (c != null) line.play(c.getLocation(), c);
    }

    private static Color parseColor(String rgb) {
        String[] parts = rgb.split(",");
        if (parts.length != 3) throw new IllegalArgumentException("Expected R,G,B but got '" + rgb + "'");
        return Color.fromRGB(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()));
    }

    /** Each gun has its own shot sound, so you can hear which one just went off. */
    @Override
    protected ShotParams shotParamsFor(Hero hero) {
        return new ShotParams(null, null, 0.0, firingRight ? rightFireSound : leftFireSound, trailVisual, hitVisual);
    }

    // ------------------------------------------------------------------ lanes

    /** The shooter's right, flat. */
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

    // ------------------------------------------------------------------ one arm (he fired the other one)

    private boolean oneArm() {
        return oneArmLeft > 0;
    }

    /**
     * Guns he can shoot right now: 2 normally, 1 with an arm fired off, and as Not Dead Yet's head however many
     * arms he's picked back up (0-2). With one gun it's always the right one, in one lane, and no Double Tap.
     */
    private int guns(Hero hero) {
        if (hero.findAbility(DeadpoolUlt.class).map(DeadpoolUlt::gunsAway).orElse(false)) return 0; // Arm-ageddon or the katanas
        if (katanaStance(hero)) return 0; // Redpool's katanas are out
        int arms = NotDeadYet.of(hero).map(NotDeadYet::armsBack).orElse(2);
        return oneArm() ? Math.min(arms, 1) : arms;
    }

    /** He just fired his left arm off: right gun only (one lane, no Double Tap) for {@code ticks}. */
    void loseArm(Hero hero, int ticks) {
        oneArmLeft = Math.max(1, ticks);
        rightNext = true;
        pairVictim = null;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        EntityEquipment eq = self != null ? self.getEquipment() : null;
        if (eq != null) eq.setItemInOffHand(null);
        showGuns(hero);
    }

    private void tickOneArm(Hero hero) {
        if (oneArmLeft <= 0) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        Location eye = c.getEyeLocation();
        if (oneArmLeft % 4 == 0) { // the stump drips
            Vector left = right(eye).multiply(-0.35);
            eye.getWorld().spawnParticle(Particle.DUST, eye.clone().subtract(0, 0.45, 0).add(left), 2, 0.05, 0.05, 0.05, 0,
                    new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.0f));
        }
        if (--oneArmLeft > 0) return;
        // Healing factor: it grows back.
        Location shoulder = eye.clone().subtract(0, 0.45, 0).add(right(eye).multiply(-0.35));
        shoulder.getWorld().spawnParticle(Particle.BLOCK, shoulder, 14, 0.15, 0.2, 0.15, Material.REDSTONE_BLOCK.createBlockData());
        shoulder.getWorld().playSound(shoulder, org.bukkit.Sound.ENTITY_SLIME_SQUISH, 0.8f, 0.7f);
        c.sendActionBar(Component.text("...and the arm's back.", NamedTextColor.RED));
        resyncGuns = true;
    }

    /**
     * Gun Kick: both deagles at once - one bullet down each lane (just the right one if he only has one gun),
     * without swapping which gun is next. False if he has no gun to fire.
     */
    boolean fireBoth(Hero hero) {
        int guns = guns(hero);
        if (guns == 0 || eating(hero)) return false;
        boolean wasRight = rightNext;
        for (int i = 0; i < Math.min(2, guns); i++) {
            firingRight = i == 0;
            hitThisShot = false;
            super.fireSingleShot(hero);
            Location start = getStartLocation(hero);
            Vector dir = getDirection(start);
            hero.findAbility(BagOfTricks.class).ifPresent(bag -> bag.shotFired(hero, start, dir, range));
            shotForGrenades(hero, start, dir);
            Location muzzle = start.clone().add(dir.clone().multiply(0.8));
            muzzle.getWorld().spawnParticle(Particle.FLASH, muzzle, 1, 0, 0, 0, 0, Color.WHITE);
            muzzle.getWorld().spawnParticle(Particle.LARGE_SMOKE, muzzle, 3, 0.05, 0.05, 0.05, 0.02);
        }
        rightNext = wasRight;
        return true;
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        boolean bothGuns = guns(hero) >= 2;
        firingRight = !bothGuns || rightNext;
        hitThisShot = false;
        super.fireSingleShot(hero);
        // A Bag of Tricks powder keg in this bullet's lane blows up.
        Location start = getStartLocation(hero);
        Vector dir = getDirection(start);
        hero.findAbility(BagOfTricks.class).ifPresent(bag -> bag.shotFired(hero, start, dir, range));
        shotForGrenades(hero, start, dir);
        if (!hitThisShot) missed(hero);
        if (bothGuns) rightNext = !rightNext; // one gun: it's the right one every time
        showGuns(hero);
    }

    // ------------------------------------------------------------------ Double Tap

    @Override
    protected void onBeforeImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (cause != ImpactCause.HIT || victim == null) return;
        hitThisShot = true;
        misses = 0;
        long now = System.currentTimeMillis();
        doubleTapNow = victim.getUniqueId().equals(pairVictim) && pairRight != firingRight
                && now - pairAt <= doubleTapWindowMs;
        if (doubleTapNow) {
            pairVictim = null; // the pair is spent
        } else {
            pairVictim = victim.getUniqueId();
            pairRight = firingRight;
            pairAt = now;
        }
    }

    @Override
    protected double calcDamage(Hero hero, LivingEntity victim) {
        double base = super.calcDamage(hero, victim);
        return doubleTapNow ? base + doubleTapDamageBonus : base; // flat, on top of the (dropped-off) shot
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

    /** Two gold slashes crossing on the victim, facing the shooter. */
    private void goldX(Hero hero, LivingEntity victim) {
        World world = victim.getWorld();
        Location c = victim.getLocation().add(0, victim.getHeight() * 0.55, 0);
        Vector side = right(hero.getController().getEyeLocation());
        Vector up = new Vector(0, 1, 0);
        for (double t = -0.6; t <= 0.6001; t += 0.1) {
            world.spawnParticle(Particle.DUST, c.clone().add(side.clone().multiply(t)).add(up.clone().multiply(t)), 1, 0, 0, 0, 0, GOLD);
            world.spawnParticle(Particle.DUST, c.clone().add(side.clone().multiply(t)).add(up.clone().multiply(-t)), 1, 0, 0, 0, 0, GOLD);
        }
        world.spawnParticle(Particle.CRIT, c, 14, 0.25, 0.3, 0.25, 0.35);
        world.spawnParticle(Particle.WAX_ON, c, 8, 0.3, 0.35, 0.3, 0.5);
    }

    private void quip(Hero hero, String[] lines, NamedTextColor color) {
        if (ThreadLocalRandom.current().nextDouble() >= quipChance) return;
        Controller c = hero.getController();
        if (c == null) return;
        c.sendActionBar(Component.text(lines[ThreadLocalRandom.current().nextInt(lines.length)], color));
    }

    // ------------------------------------------------------------------ the two guns

    private boolean headless(Hero hero) {
        return NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false);
    }

    /** The chimichanga's in his hand: right-click eats it instead of shooting. */
    private static boolean eating(Hero hero) {
        return Chimichanga.isOut(hero) || hero.findAbility(BagOfTricks.class).map(BagOfTricks::isFoodOut).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !eating(hero) && guns(hero) > 0 && super.canUse(hero); // a head needs an arm back to shoot
    }

    /** Raised gun = the one that fires next: right in the main hand, left in the off hand. */
    private void showGuns(Hero hero) {
        Controller c = hero.getController();
        int guns = guns(hero);
        if (c == null || c.getEntity() == null || hero.isRespawning() || guns == 0 || eating(hero)) return;
        if (guns < 2) rightNext = true; // one gun: always the right one
        CosmeticManager.setHeldModel(hero, rightNext ? raisedTexture : loweredTexture);
        ItemStack right = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (right != null && !right.getType().isAir()) {
            right.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, activeGlint && rightNext);
        }
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq == null) return;
        if (guns < 2) eq.setItemInOffHand(null); // that arm's somewhere across the map
        else eq.setItemInOffHand(leftGun(hero, rightNext ? loweredTexture : raisedTexture, activeGlint && !rightNext));
    }

    private ItemStack leftGun(Hero hero, String texture, boolean glint) {
        return ItemBuilder.from(Material.STICK)
                .name(Component.text("Left Deagle"))
                .unbreakable(true)
                .enchantGlint(glint)
                .modelData(hero.getName(), texture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    /** Re-dress both guns (after respawning or regrowing). */
    void resync() {
        resyncGuns = true;
    }

    // ------------------------------------------------------------------ aim dot

    /** Traces the raised gun's lane and shows Deadpool (only him) where its bullet would land. */
    private void showAimDot(Hero hero) {
        if (!aimDot) return;
        Controller c = hero.getController();
        if (c == null || !(c.getEntity() instanceof Player player) || !c.isPlayer()) return;
        if (hero.isRespawning() || guns(hero) == 0 || eating(hero)) return;

        boolean was = firingRight;
        firingRight = rightNext;
        Location start = getStartLocation(hero);
        Vector dir = getDirection(start).normalize();
        firingRight = was;

        var enemies = Targeting.enemies(player, true);
        RayTraceResult hit = player.getWorld().rayTrace(start, dir, aimDotRange, FluidCollisionMode.NEVER, true,
                Math.max(0.05, radius), e -> e instanceof LivingEntity le && enemies.contains(le));
        if (hit == null) return; // nothing out there (the sky, the void): no dot

        double distance = hit.getHitPosition().distance(start.toVector());
        Location at = hit.getHitPosition().toLocation(player.getWorld()).subtract(dir.clone().multiply(0.08));
        float size = (float) Math.max(0.5, Math.min(3.5, 0.45 + distance * 0.045)); // about the same size on screen
        Color color = rightNext ? rightDotColor : leftDotColor;
        if (hit.getHitEntity() != null) { // on an enemy: bigger, with a white core
            mine(player, at, color, Math.min(4.0f, size * 1.6f));
            mine(player, at, Color.WHITE, size * 0.6f);
        } else {
            mine(player, at, color, size);
        }
    }

    /** A dust particle only {@code viewer} sees, at any distance. */
    private static void mine(Player viewer, Location at, Color color, float size) {
        new com.destroystokyo.paper.ParticleBuilder(Particle.DUST)
                .location(at)
                .count(1)
                .data(new Particle.DustOptions(color, size))
                .receivers(viewer)
                .force(true)
                .spawn();
    }

    /**
     * The side arrow: a subtitle (no title) with the arrow pushed to one side by spaces, so it sits beside the
     * crosshair. Re-sent when the guns swap, and refreshed before it fades; cleared while he can't shoot.
     */
    private void showArrow(Hero hero) {
        if (!aimArrow) return;
        Controller c = hero.getController();
        if (c == null || !c.isPlayer() || c.getEntity() == null) return;
        boolean canShoot = !hero.isRespawning() && guns(hero) > 0 && !eating(hero);
        if (!canShoot) {
            if (arrowShownRight != null) {
                c.sendTitle(Component.empty(), Component.empty(), 0, 1, 0);
                arrowShownRight = null;
            }
            return;
        }
        if (arrowShownRight != null && arrowShownRight == rightNext && --arrowRefresh > 0) return;
        // The arrow is a glyph from the pack's deadpool_hud font, lifted (by its ascent) from the subtitle line up
        // to crosshair height. The padding is plain spaces in the normal font (4 units each) - they can never show
        // as missing-glyph boxes, even on a client with an older copy of the pack. Siblings, not children: a child
        // would inherit the arrow's font.
        Component pad = Component.text(" ".repeat(arrowPadding)).font(DEFAULT_FONT);
        Component arrow = rightNext
                ? Component.textOfChildren(pad, Component.text("", TextColor.color(rightDotColor.asRGB())).font(HUD_FONT))
                : Component.textOfChildren(Component.text("", TextColor.color(leftDotColor.asRGB())).font(HUD_FONT), pad);
        c.sendTitle(Component.empty(), arrow, 0, 60, 0);
        arrowShownRight = rightNext;
        arrowRefresh = 40;
    }

    @Override
    protected void onRangedTick(Hero hero) {
        if (katanaDash != null) katanaDash.tick(hero);
        tickOneArm(hero);
        showAimDot(hero);
        showArrow(hero);
        if (--syncIn > 0 && !resyncGuns) return;
        syncIn = 10;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning() || guns(hero) == 0) return;
        EntityEquipment eq = c.getEntity().getEquipment();
        // The off hand gets emptied by respawns and inventory resets; put the left gun back (unless that arm's gone).
        if (resyncGuns || (eq != null && guns(hero) >= 2 && eq.getItemInOffHand().getType() != Material.STICK)) {
            resyncGuns = false;
            showGuns(hero);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        rightNext = true; // a respawn hands him the raised right gun again
        oneArmLeft = 0; // and both arms
        pairVictim = null;
        misses = 0;
        resyncGuns = true;
        if (katanaDash != null) katanaDash.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        if (katanaDash != null) katanaDash.onOwnerLost(hero);
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        EntityEquipment eq = self != null ? self.getEquipment() : null;
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) eq.setItemInOffHand(null);
    }
}
