package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

public class Deadeye extends Hitscan {
    private final int clickCount;
    private final int clickIntervalTicks;
    private final int postShotLockoutTicks;
    private final String scopeItemTexture;
    private final String scopeItemSkin;
    private final SoundEffect clickSound;
    private final VisualEffect clickVisual;

    private boolean charging;
    private int ticksElapsed;
    private @Nullable ItemStack savedPrimaryItem;

    public Deadeye(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.clickCount = Configs.requireInt(this.config, "click_count");
        this.clickIntervalTicks = Configs.requireInt(this.config, "click_interval_ticks");
        this.postShotLockoutTicks = Configs.requireInt(this.config, "post_shot_lockout_ticks");
        if (clickCount < 0) {
            throw new IllegalStateException("Deadeye click_count must be >= 0, got " + clickCount);
        }
        if (clickIntervalTicks <= 0) {
            throw new IllegalStateException("Deadeye click_interval_ticks must be > 0, got " + clickIntervalTicks);
        }
        if (postShotLockoutTicks < 0) {
            throw new IllegalStateException("Deadeye post_shot_lockout_ticks must be >= 0, got " + postShotLockoutTicks);
        }
        this.scopeItemTexture = Configs.requireString(this.config, "scope_item_texture");
        this.scopeItemSkin = Configs.requireString(this.config, "scope_item_skin");
        this.clickSound = new SoundEffect(Configs.requireSection(this.config, "visuals.click_sound"));
        this.clickVisual = VisualEffect.optional(this.config, "visuals.click_visual");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !charging && !isClusterbuckArmed(hero);
    }

    @Override
    public void perform(Hero hero) {
        // execute() already started the cooldown and paid the energy at the sneak press. Undo both:
        // they are paid again only when the shot fires, so a cancelled charge costs nothing.
        // (reset() would restart the full cooldown from now, not clear it.)
        cooldown.forceReady();
        hero.getEnergy().changeEnergy(getEnergyCost());
        charging = true;
        ticksElapsed = 0;
        equipScope(hero);
        hero.suppressPrimary(2);
    }

    @Override
    protected void onRangedTick(Hero hero) {
        if (!charging) return;

        Controller controller = hero.getController();
        if (!controller.isSneaking()
                || hero.isRespawning()
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || isClusterbuckArmed(hero)) {
            cancel(hero);
            return;
        }

        hero.suppressPrimary(2);
        // Sneak only raises the scope: the count runs while the player looks through it, and starts
        // over if they lower it. Bots have no client to scope with, so they count from the sneak press.
        if (controller.isPlayer() && !isScoping((Player) controller.getEntity())) {
            ticksElapsed = 0;
            return;
        }
        ticksElapsed++;

        int totalTicks = (clickCount + 1) * clickIntervalTicks;
        if (ticksElapsed < totalTicks) {
            if (ticksElapsed % clickIntervalTicks == 0) {
                Location loc = controller.getLocation();
                clickSound.play(loc, controller);
                clickVisual.play(loc);
            }
            return;
        }

        charging = false;
        ticksElapsed = 0;
        restorePrimaryItem(hero);
        hero.suppressPrimary(postShotLockoutTicks);
        cooldown.start(0);
        hero.getEnergy().changeEnergy(-getEnergyCost());
        fireSingleShot(hero);
    }

    private static boolean isScoping(Player player) {
        return player.isHandRaised() && player.getActiveItem().getType() == Material.SPYGLASS;
    }

    /** Cancels an active charge, restoring the original weapon with no shot, no cooldown and no energy spent. */
    public void cancel(Hero hero) {
        if (!charging) return;
        charging = false;
        ticksElapsed = 0;
        restorePrimaryItem(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        cancel(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        cancel(hero);
        super.onOwnerLost(hero);
    }

    private void equipScope(Hero hero) {
        Controller controller = hero.getController();
        ItemStack current = controller.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        savedPrimaryItem = current != null ? current.clone() : null;

        HeroSkin heroSkin = hero.getSkin();
        ConfigurationSection handOverride = heroSkin != null ? heroSkin.getHandOverride() : null;
        String heroKey = handOverride != null ? handOverride.getString("hero", hero.getName()) : hero.getName();

        ItemStack spyglass = ItemBuilder.from(Material.SPYGLASS)
                .name(Component.text(name, NamedTextColor.GOLD))
                .unbreakable(true)
                .modelData(heroKey, scopeItemTexture, scopeItemSkin)
                .build();
        controller.setInventoryItem(CosmeticManager.SLOT_PRIMARY, spyglass);
    }

    private void restorePrimaryItem(Hero hero) {
        if (savedPrimaryItem == null) return;
        ItemStack toRestore = savedPrimaryItem;
        savedPrimaryItem = null;
        Controller controller = hero.getController();
        if (controller != null) {
            controller.setInventoryItem(CosmeticManager.SLOT_PRIMARY, toRestore);
        }
    }

    private static boolean isClusterbuckArmed(Hero hero) {
        return hero.findAbility(Clusterbuck.class).map(Clusterbuck::isArmed).orElse(false);
    }
}
