package me.stolyy.heroes.ability.kit.crossbone;

import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Crossbone's primary weapon ({@code type: barrage}): owns the vanilla {@link Material#CROSSBOW}
 * load/fire seam, authoritative {@link LoadedShot} state, each armed shot's {@link ArmMode}, hidden Quick Charge swapping,
 * slot-9 dummy arrow gating, tracked vanilla arrows & fireworks (a shot's first projectile is the
 * one vanilla fired, the rest are launched from the shooter), and Barrage's sequential stream.
 */
public class CrossboneCrossbow extends BaseAbility {
    public interface ArrowHandler {
        void onEntityHit(Hero hero, LivingEntity victim, AbstractArrow arrow);
        void onGroundHit(Hero hero, AbstractArrow arrow, Block hitBlock);
        default void onExpired(Hero hero, AbstractArrow arrow) {}
        default double maxRange() { return 0.0; }
    }

    public interface FireworkHandler {
        void onExplode(Hero hero, Firework firework, Location location);
    }

    private static final class TrackedArrow {
        final AbstractArrow arrow;
        final ArrowHandler handler;
        final Location origin;
        Location prevLoc;

        TrackedArrow(AbstractArrow arrow, ArrowHandler handler) {
            this.arrow = arrow;
            this.handler = handler;
            this.origin = arrow.getLocation().clone();
            this.prevLoc = arrow.getLocation().clone();
        }
    }

    private static final class TrackedFirework {
        final FireworkHandler handler;
        final double hitRadius;
        Location prevLoc;
        boolean exploded = false;

        TrackedFirework(FireworkHandler handler, double hitRadius, Location origin) {
            this.handler = handler;
            this.hitRadius = hitRadius;
            this.prevLoc = origin;
        }
    }

    // Vanilla crossbow draw time: 25 ticks, 5 fewer per Quick Charge level.
    private static final int VANILLA_DRAW_TICKS = 25;
    private static final int DRAW_TICKS_PER_QUICK_CHARGE = 5;

    private final double arrowSpeed;
    private final double hitRadius;
    private final double spreadDeg;
    private final long burstDelayMs;
    private final int defaultQuickCharge;
    private final boolean additiveKnockback;
    private final SoundEffect fireSound;
    private final SoundEffect hitSound;
    private final SoundEffect drawnSound;

    private Quiver quiver;
    private @Nullable LoadedShot loadedShot;

    // True once the full-draw cue has played for the draw in progress.
    private boolean drawnCuePlayed = false;

    // Barrage sequential stream state
    private int barrageRemaining = 0;
    private int barrageTickCounter = 0;

    private final Map<UUID, TrackedArrow> activeArrows = new HashMap<>();
    private final Map<UUID, TrackedFirework> activeFireworks = new HashMap<>();

    // Set only while handleShoot runs: vanilla's projectile for that event until a launch claims it.
    private @Nullable Entity unclaimedVanillaShot;

    public CrossboneCrossbow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.arrowSpeed = Configs.requireDouble(this.config, "speed");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.spreadDeg = Configs.requireDouble(this.config, "spread_deg");
        this.burstDelayMs = Configs.requireLong(this.config, "burst_delay_ms");
        this.defaultQuickCharge = Configs.requireInt(this.config, "quick_charge_level");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.drawnSound = new SoundEffect(Configs.requireSection(this.config, "visuals.drawn_sound"));
    }

    @Override
    public void initialize(Hero hero) {
        this.quiver = hero.findAbility(Quiver.class)
                .orElseThrow(() -> new IllegalStateException(
                        "CrossboneCrossbow on hero '" + hero.getName() + "' requires a Quiver passive"));
    }

    public Quiver getQuiver() {
        return quiver;
    }

    public boolean isLoaded() {
        return loadedShot != null;
    }

    public @Nullable LoadedShot getLoadedShot() {
        return loadedShot;
    }

    /** True while the player is actively drawing an unloaded vanilla crossbow. */
    public boolean isLoading(Hero hero) {
        if (isLoaded()) return false;
        Controller controller = hero.getController();
        if (controller == null || !(controller.getEntity() instanceof Player p)) return false;
        if (!p.isHandRaised()) return false;
        ItemStack active = p.getActiveItem();
        return active.getType() == Material.CROSSBOW;
    }

    /** True when another priority armed ability (e.g. Thundershot) currently blocks secondary arming. */
    public boolean hasPriorityArmed(Hero hero, @Nullable ArmedCrossbowShot except) {
        for (Ability ability : hero.getAbilities()) {
            if (ability instanceof ArmedCrossbowShot armed && armed != except
                    && armed.hasPriority() && armed.isArmed()) {
                return true;
            }
        }
        return false;
    }

    private @Nullable ArmedCrossbowShot activeArmedShot(Hero hero) {
        ArmedCrossbowShot chosen = null;
        for (Ability ability : hero.getAbilities()) {
            if (ability instanceof ArmedCrossbowShot armed && armed.isArmed()) {
                if (armed.hasPriority()) return armed;
                if (chosen == null) chosen = armed;
            }
        }
        return chosen;
    }

    /**
     * Called by an {@link ArmedCrossbowShot} immediately after arming: applies its {@link ArmMode} to the
     * crossbow, then refreshes Quick Charge + slot-9 arrow state.
     */
    public void onAbilityArmed(Hero hero, ArmedCrossbowShot newlyArmed) {
        switch (newlyArmed.armMode()) {
            case LOAD_NEXT -> { }
            case OVERRIDE -> {
                if (loadedShot != null) loadedShot = LoadedShot.of(newlyArmed);
            }
            case INSTANT_LOAD -> loadedShot = LoadedShot.of(newlyArmed);
            case INSTANT_FIRE -> fire(hero, LoadedShot.of(newlyArmed));
        }
        syncCrossbowItem(hero);
    }

    public void handleLoad(Hero hero, EntityLoadCrossbowEvent event) {
        event.setConsumeItem(false);
        if (!canStartLoad(hero)) {
            // Already loaded in Java state (resync the item and ignore the duplicate), or nothing to load with.
            event.setCancelled(true);
            syncCrossbowItem(hero);
            return;
        }

        ArmedCrossbowShot armed = activeArmedShot(hero);
        loadedShot = armed != null ? LoadedShot.of(armed) : LoadedShot.BARRAGE;

        // Let EntityLoadCrossbowEvent finish cleanly so vanilla exits the drawing state, then
        // re-apply authoritative CrossbowMeta (needed for FIREWORK_ROCKET visuals since vanilla
        // only loads ARROW from inventory slot 9) and slot-9 state on the very next tick.
        Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> {
            if (!hero.isEliminated() && hero.getController() != null) {
                syncCrossbowItem(hero);
            }
        });
    }

    /**
     * Fires the loaded shot. Vanilla has already emptied the crossbow's charged projectiles, so the
     * item and {@link #loadedShot} both end up empty. The shot's first launch takes the projectile
     * vanilla created for this event; if nothing takes it (no shot loaded, outside the practice
     * arena, or the crossbow still held the other item) the event is cancelled so it never spawns.
     */
    public void handleShoot(Hero hero, EntityShootBowEvent event) {
        dropDisarmedLoad();
        LoadedShot shot = loadedShot;
        loadedShot = null;
        syncCrossbowItem(hero);

        unclaimedVanillaShot = event.getProjectile();
        try {
            if (shot != null) fire(hero, shot);
        } finally {
            if (unclaimedVanillaShot != null) {
                unclaimedVanillaShot = null;
                event.setCancelled(true);
            }
        }
    }

    /**
     * Fires {@code shot} and pays for it now: arrows leave the Quiver when a shot fires, never when it loads, so a
     * Barrage is as many arrows as the Quiver holds at this moment.
     */
    private void fire(Hero hero, LoadedShot shot) {
        Vector aim = hero.getController().getEyeLocation().getDirection().normalize();
        ArmedCrossbowShot source = shot.source();
        if (source == null) {
            int volley = quiver.consumeAll();
            if (volley <= 0) return;
            hero.triggerAbilityUse(this);
            startBarrage(hero, volley);
            return;
        }
        int commit = source.arrowsToCommit(quiver.getArrows());
        if (commit < 0) {
            // Another shot spent the arrows since this one was loaded.
            source.disarm();
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.crossbone.no-arrows"));
            return;
        }
        quiver.consume(commit);
        hero.triggerAbilityUse(source);
        source.fireLoaded(hero, this, source.shotCountForLoad(commit), aim);
    }

    /** A loaded armed shot whose ability has been disarmed since (its window ran out, another was armed) is an ordinary load again. */
    private void dropDisarmedLoad() {
        if (loadedShot != null && loadedShot.source() != null && !loadedShot.source().isArmed()) {
            loadedShot = LoadedShot.BARRAGE;
        }
    }

    private void startBarrage(Hero hero, int count) {
        if (count <= 0) return;
        fireBarrageArrow(hero);
        barrageRemaining = count - 1;
        barrageTickCounter = 0;
    }

    private void fireBarrageArrow(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null) return;
        Location eye = controller.getEyeLocation();
        if (!PracticeManager.isWithinPracticeBounds(hero, eye)) return;

        Vector dir = spreadDeg > 0
                ? VectorUtil.randomSpread(eye.getDirection(), spreadDeg)
                : eye.getDirection().clone().normalize();
        fireSound.play(controller.getLocation(), controller);

        launchTrackedArrow(hero, dir, arrowSpeed, new ArrowHandler() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow arrow) {
                hitSound.play(victim.getEyeLocation(), h.getController());
                hit(h, victim)
                        .damage(damage)
                        .knockback(knockback)
                        .direction(arrow.getVelocity())
                        .accumulate(additiveKnockback)
                        .execute();
                arrow.remove();
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow arrow, Block hitBlock) {
                arrow.remove();
            }
        });
    }

    /**
     * Launches an arrow from the shooter at {@code direction * speed}, with none of the shooter's own
     * momentum, and tracks it for {@code handler}. Inside {@link #handleShoot} the first launch is the
     * arrow vanilla fired; later ones (the rest of a Barrage stream) are launched the vanilla way.
     */
    public AbstractArrow launchTrackedArrow(Hero hero, Vector direction, double speed, ArrowHandler handler) {
        Vector velocity = direction.clone().normalize().multiply(speed);
        Arrow arrow = launch(hero, Arrow.class, a -> {
            a.setVelocity(velocity);
            a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            a.setCritical(false);
        });
        activeArrows.put(arrow.getUniqueId(), new TrackedArrow(arrow, handler));
        return arrow;
    }

    /**
     * Firework counterpart of {@link #launchTrackedArrow}: {@code setup} configures the rocket before it
     * enters the world, then its velocity is set to {@code direction * speed}. The rocket detonates on the
     * first enemy that comes within {@code hitRadius} of its path (0 leaves that to vanilla's own collision).
     */
    public void launchTrackedFirework(Hero hero, Vector direction, double speed, double hitRadius,
                                      Consumer<Firework> setup, FireworkHandler handler) {
        Vector velocity = direction.clone().normalize().multiply(speed);
        Firework rocket = launch(hero, Firework.class, fw -> {
            setup.accept(fw);
            fw.setVelocity(velocity);
        });
        activeFireworks.put(rocket.getUniqueId(), new TrackedFirework(handler, hitRadius, rocket.getLocation()));
    }

    /**
     * Claims the projectile vanilla created for the shoot event being handled when it is a {@code type},
     * otherwise launches a new one from the shooter. {@code setup} runs before either enters the world.
     */
    private <T extends Projectile> T launch(Hero hero, Class<T> type, Consumer<? super T> setup) {
        if (type.isInstance(unclaimedVanillaShot)) {
            T projectile = type.cast(unclaimedVanillaShot);
            unclaimedVanillaShot = null;
            setup.accept(projectile);
            return projectile;
        }
        return hero.getController().getEntity().launchProjectile(type, null, setup);
    }

    public boolean ownsArrow(UUID arrowId) {
        return activeArrows.containsKey(arrowId);
    }

    public boolean ownsFirework(UUID fireworkId) {
        return activeFireworks.containsKey(fireworkId);
    }

    public void handleArrowEntityHit(Hero hero, AbstractArrow arrow, LivingEntity victim) {
        TrackedArrow tracked = activeArrows.remove(arrow.getUniqueId());
        if (tracked == null) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, arrow.getLocation())
                || !PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) {
            arrow.remove();
            tracked.handler.onExpired(hero, arrow);
            return;
        }
        tracked.handler.onEntityHit(hero, victim, arrow);
    }

    public void handleArrowGroundHit(Hero hero, AbstractArrow arrow, Block hitBlock) {
        TrackedArrow tracked = activeArrows.remove(arrow.getUniqueId());
        if (tracked == null) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, arrow.getLocation())) {
            arrow.remove();
            tracked.handler.onExpired(hero, arrow);
            return;
        }
        tracked.handler.onGroundHit(hero, arrow, hitBlock);
    }

    public void handleFireworkExplode(Hero hero, Firework firework) {
        // Keep the entry in activeFireworks until the entity becomes invalid so the vanilla blast
        // EntityDamageByEntityEvent that fires after FireworkExplodeEvent stays recognized and cancelled.
        TrackedFirework tracked = activeFireworks.get(firework.getUniqueId());
        if (tracked == null || tracked.exploded) return;
        tracked.exploded = true;
        Location loc = firework.getLocation();
        if (!PracticeManager.isWithinPracticeBounds(hero, loc)) return;
        tracked.handler.onExplode(hero, firework, loc);
    }

    public void syncCrossbowItem(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null || !controller.isPlayer()) return;

        ItemStack slot0 = controller.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (slot0 != null && slot0.getType() == Material.CROSSBOW && slot0.getItemMeta() instanceof CrossbowMeta meta) {
            ArmedCrossbowShot armed = activeArmedShot(hero);
            int targetQc = armed != null ? armed.quickChargeLevel(defaultQuickCharge) : defaultQuickCharge;
            int currentQc = meta.getEnchantLevel(Enchantment.QUICK_CHARGE);
            boolean dirty = false;

            if (currentQc != targetQc) {
                meta.removeEnchant(Enchantment.QUICK_CHARGE);
                if (targetQc > 0) {
                    meta.addEnchant(Enchantment.QUICK_CHARGE, targetQc, true);
                }
                dirty = true;
            }
            if (!meta.hasItemFlag(ItemFlag.HIDE_ENCHANTS)) {
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                dirty = true;
            }

            if (loadedShot == null) {
                if (meta.hasChargedProjectiles()) {
                    meta.setChargedProjectiles(List.of());
                    dirty = true;
                }
            } else {
                Material expected = loadedShot.fireworkVisual() ? Material.FIREWORK_ROCKET : Material.ARROW;
                List<ItemStack> current = meta.getChargedProjectiles();
                if (current.size() != 1 || current.get(0).getType() != expected) {
                    meta.setChargedProjectiles(List.of(new ItemStack(expected)));
                    dirty = true;
                }
            }

            if (dirty) {
                slot0.setItemMeta(meta);
            }
        }

        // Slot 9 dummy arrow gates vanilla loading: present only when unloaded and a load is allowed.
        boolean allowLoad = canStartLoad(hero);
        ItemStack slot9 = controller.getInventoryItem(CosmeticManager.SLOT_QUIVER);
        if (allowLoad) {
            if (slot9 == null || slot9.getType() != Material.ARROW) {
                controller.setInventoryItem(CosmeticManager.SLOT_QUIVER, ItemBuilder.from(Material.ARROW)
                        .name(Component.text("Quiver"))
                        .build());
            }
        } else if (slot9 != null && !slot9.getType().isAir()) {
            controller.setInventoryItem(CosmeticManager.SLOT_QUIVER, null);
        }
    }

    private boolean canStartLoad(Hero hero) {
        if (loadedShot != null) return false;
        if (quiver == null) return false;
        ArmedCrossbowShot armed = activeArmedShot(hero);
        if (armed != null) {
            return armed.arrowsToCommit(quiver.getArrows()) >= 0;
        }
        return quiver.getArrows() >= 1;
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null) {
            syncCrossbowItem(hero);
        }
    }

    @Override
    public void perform(Hero hero) {
        // Driven by vanilla crossbow events via CrossboneListener.
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    private int drawTicks(Hero hero) {
        ArmedCrossbowShot armed = activeArmedShot(hero);
        int quickCharge = armed != null ? armed.quickChargeLevel(defaultQuickCharge) : defaultQuickCharge;
        return Math.max(0, VANILLA_DRAW_TICKS - DRAW_TICKS_PER_QUICK_CHARGE * quickCharge);
    }

    @Override
    protected void onTick(Hero hero) {
        dropDisarmedLoad();

        // 0. Cue the moment the draw is complete; releasing is still up to the player.
        if (isLoading(hero) && hero.getController().getEntity() instanceof Player drawing) {
            if (!drawnCuePlayed && drawing.getActiveItemUsedTime() >= drawTicks(hero)) {
                drawnCuePlayed = true;
                drawnSound.play(drawing.getLocation(), hero.getController());
            }
        } else {
            drawnCuePlayed = false;
        }

        // 1. Advance sequential Barrage stream.
        if (barrageRemaining > 0 && !hero.isEliminated() && !hero.isRespawning()) {
            barrageTickCounter++;
            if (barrageTickCounter * Heroes.MS_PER_TICK >= burstDelayMs) {
                barrageTickCounter = 0;
                barrageRemaining--;
                fireBarrageArrow(hero);
            }
        }

        // 2. Sweep tracked vanilla arrows (same pattern as GreenHoodBow) + enforce maxRange / bounds.
        LivingEntity shooter = hero.getController() != null ? hero.getController().getEntity() : null;
        for (TrackedArrow tracked : new ArrayList<>(activeArrows.values())) {
            AbstractArrow arrow = tracked.arrow;
            if (!arrow.isValid() || shooter == null) {
                activeArrows.remove(arrow.getUniqueId());
                if (shooter != null) tracked.handler.onExpired(hero, arrow);
                continue;
            }
            Location current = arrow.getLocation();
            double maxRange = tracked.handler.maxRange();
            if (!PracticeManager.isWithinPracticeBounds(hero, current)
                    || current.getY() < current.getWorld().getMinHeight()
                    || (maxRange > 0 && current.distanceSquared(tracked.origin) >= maxRange * maxRange)) {
                activeArrows.remove(arrow.getUniqueId());
                arrow.remove();
                tracked.handler.onExpired(hero, arrow);
                continue;
            }

            Vector delta = current.toVector().subtract(tracked.prevLoc.toVector());
            if (delta.lengthSquared() < 0.0001) {
                tracked.prevLoc = current;
                continue;
            }
            Set<LivingEntity> victims = Hitbox.box(tracked.prevLoc, delta, hitRadius, hitRadius, delta.length())
                    .exclude(shooter)
                    .excludeTeammates(shooter)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())
                            && GameManager.canTarget(shooter, victim))
                    .pierce(false)
                    .get();
            tracked.prevLoc = current;

            if (!victims.isEmpty()) {
                activeArrows.remove(arrow.getUniqueId());
                tracked.handler.onEntityHit(hero, victims.iterator().next(), arrow);
            }
        }

        // 3. Clean out invalid fireworks (e.g. removed out-of-bounds) and detonate one on the first enemy its
        //    path touches; the blast itself comes from the explode event that follows.
        for (Map.Entry<UUID, TrackedFirework> entry : new ArrayList<>(activeFireworks.entrySet())) {
            UUID fwId = entry.getKey();
            TrackedFirework tracked = entry.getValue();
            var entity = Bukkit.getEntity(fwId);
            if (!(entity instanceof Firework fw) || !fw.isValid()) {
                activeFireworks.remove(fwId);
                continue;
            }
            Location current = fw.getLocation();
            if (!PracticeManager.isWithinPracticeBounds(hero, current)) {
                activeFireworks.remove(fwId);
                fw.remove();
                continue;
            }
            if (tracked.exploded || tracked.hitRadius <= 0 || shooter == null) continue;
            Vector delta = current.toVector().subtract(tracked.prevLoc.toVector());
            if (delta.lengthSquared() < 0.0001) continue;
            boolean touched = !Hitbox.box(tracked.prevLoc, delta, tracked.hitRadius, tracked.hitRadius, delta.length())
                    .exclude(shooter)
                    .excludeTeammates(shooter)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())
                            && GameManager.canTarget(shooter, victim))
                    .pierce(false)
                    .get()
                    .isEmpty();
            tracked.prevLoc = current;
            if (touched) fw.detonate();
        }

        // 4. Keep slot 0 & slot 9 in sync as Quiver regenerates or armed state changes.
        if (!hero.isEliminated()) {
            syncCrossbowItem(hero);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        barrageRemaining = 0;
        barrageTickCounter = 0;
        loadedShot = null;
        syncCrossbowItem(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        barrageRemaining = 0;
        barrageTickCounter = 0;
        loadedShot = null;
        for (TrackedArrow tracked : activeArrows.values()) {
            if (tracked.arrow.isValid()) tracked.arrow.remove();
        }
        activeArrows.clear();
        for (UUID fwId : new ArrayList<>(activeFireworks.keySet())) {
            var entity = Bukkit.getEntity(fwId);
            if (entity != null && entity.isValid()) entity.remove();
        }
        activeFireworks.clear();
    }
}
