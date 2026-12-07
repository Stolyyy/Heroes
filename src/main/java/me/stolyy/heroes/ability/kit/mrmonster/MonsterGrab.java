package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mr. Monster's ultimate ({@code type: monstergrab}, "Snatch"): arms indefinitely until his next
 * landed jab or death ({@code cooldown_starts: RESOLVE}, so dying while armed burns the cooldown).
 * Marks the hotbar item with glint + armed text while armed, grants carried victims third-party
 * targeting immunity (via {@code GameManager.canTarget}), and releases before applying throw damage
 * and health-scaled knockback. He can only throw while standing on, or anywhere above, a real block:
 * off the edge of the map the victim stays on his shoulder until the carry window lapses.
 */
public class MonsterGrab extends BaseAbility {
    private static final Set<UUID> GRABBED = ConcurrentHashMap.newKeySet();

    private final int throwWindowTicks;
    private final int throwPrimaryLockoutTicks;
    private final double throwDamage;
    private final double throwKnockback;
    private final double throwLift;
    private final SoundEffect activationSound;
    private final SoundEffect grabSound;
    private final SoundEffect throwSound;
    private final StatusEffects.Spec victimStatus;
    private final StatusEffects.Spec selfStatus;

    private boolean armed;
    private boolean grabbing;
    private LivingEntity victim;
    private int throwTicksLeft;

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new DismountListener(), Heroes.getInstance());
    }

    public static void clear() {
        GRABBED.clear();
    }

    public static boolean isGrabbedVictim(UUID uuid) {
        return GRABBED.contains(uuid);
    }

    /** Prevents grabbed victims from sneaking off Mr. Monster's shoulder mid-grab. */
    public static class DismountListener implements Listener {
        @EventHandler
        public void onDismount(EntityDismountEvent event) {
            if (event.getEntity() instanceof Player victim && isGrabbedVictim(victim.getUniqueId())) {
                event.setCancelled(true);
            }
        }
    }

    public MonsterGrab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.throwWindowTicks = Configs.requireInt(this.config, "throw_window_ticks");
        this.throwPrimaryLockoutTicks = Configs.requireInt(this.config, "throw_primary_lockout_ticks");
        this.throwDamage = Configs.requireDouble(this.config, "throw_damage");
        this.throwKnockback = Configs.requireDouble(this.config, "throw_knockback");
        this.throwLift = Configs.requireDouble(this.config, "throw_lift");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.grabSound = new SoundEffect(Configs.requireSection(this.config, "visuals.grab_sound"));
        this.throwSound = new SoundEffect(Configs.requireSection(this.config, "visuals.throw_sound"));
        this.victimStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "victim_status");
        this.selfStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "self_status");
    }

    @Override
    protected boolean canUse(Hero hero) {
        // Claude #2: pressing 3 while armed or grabbing does nothing.
        return !grabbing && !armed && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        setArmedHotbarMarker(hero, true);
        activationSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.monster-grab.armed"));
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null && armed) {
            setArmedHotbarMarker(hero, true);
        }
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity jabVictim) {
        if (!armed || grabbing) return;
        armed = false;
        setArmedHotbarMarker(hero, false);
        startGrab(hero, jabVictim);
        resolveCooldown(hero);
    }

    private void startGrab(Hero hero, LivingEntity grabbed) {
        grabbing = true;
        victim = grabbed;
        throwTicksLeft = throwWindowTicks;

        GRABBED.add(grabbed.getUniqueId());
        hero.getController().addPassenger(grabbed);

        StatusEffects.applyTo(hero.getController().getEntity(), selfStatus, this, hero, null);
        StatusEffects.applyTo(grabbed, victimStatus, this, hero, null);

        hero.setPrimaryOverride(() -> executeThrow(hero));
        grabSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    protected void onTick(Hero hero) {
        if (!grabbing) return;

        if (hero.getController() == null || hero.getController().getEntity() == null
                || victim == null || victim.isDead() || !victim.isValid()
                || !hero.getController().hasPassenger(victim)) {
            release(hero);
            return;
        }

        throwTicksLeft--;
        String seconds = String.format(Locale.ROOT, "%.1f", Math.max(0, throwTicksLeft) / 20.0);
        hero.getController().sendActionBar(GameConfigManager.getMessage(
                canThrow(hero) ? "ability.monster-grab.throw-timer" : "ability.monster-grab.throw-timer-no-ground",
                Map.of("seconds", seconds)));
        if (throwTicksLeft <= 0) {
            release(hero);
        }
    }

    /** A throw needs ground under him: on it, or any real block straight below however far down. */
    private boolean canThrow(Hero hero) {
        Controller controller = hero.getController();
        return controller.isOnGround() || WallDetection.hasFloorBelow(controller.getLocation());
    }

    private void executeThrow(Hero hero) {
        if (!grabbing || !canThrow(hero)) return;
        LivingEntity thrown = victim;
        Vector direction = hero.getController().getEyeLocation().getDirection();
        // Claude #3: release BEFORE applying the throw hit so GameManager.canTarget accepts it.
        release(hero);

        hero.suppressPrimary(throwPrimaryLockoutTicks);
        throwSound.play(hero.getController().getLocation(), hero.getController());
        hit(hero, thrown)
                .damage(throwDamage)
                .knockback(throwKnockback)
                .verticalKnockback(throwLift)
                .direction(direction)
                .execute();
    }

    private void release(Hero hero) {
        if (!grabbing) return;
        grabbing = false;
        LivingEntity held = victim;
        victim = null;
        if (held != null) {
            GRABBED.remove(held.getUniqueId());
            if (hero.getController() != null) hero.getController().removePassenger(held);
        }
        StatusEffects.removeAllFrom(this);
        hero.clearPrimaryOverride();
    }

    private void setArmedHotbarMarker(Hero hero, boolean showArmed) {
        Controller controller = hero.getController();
        if (controller == null || !controller.isPlayer()) return;
        ItemStack item = controller.getInventoryItem(CosmeticManager.SLOT_SMASH);
        if (item == null || item.getType().isAir()) return;
        var meta = item.getItemMeta();
        if (meta == null) return;
        meta.setEnchantmentGlintOverride(showArmed ? true : null);
        meta.displayName(showArmed
                ? GameConfigManager.getMessage("ability.monster-grab.armed-item-name", Map.of("name", getName()))
                : Component.text(getName()));
        item.setItemMeta(meta);
    }

    @Override
    public void onDeath(Hero hero) {
        // Will's Comment 4 decision: dying while Snatch is armed burns the full cooldown (handled
        // automatically by BaseAbility.onDeath when cooldown_starts: RESOLVE is awaiting resolve).
        if (armed) {
            armed = false;
            setArmedHotbarMarker(hero, false);
        }
        release(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        armed = false;
        release(hero);
        super.onOwnerLost(hero);
    }
}
