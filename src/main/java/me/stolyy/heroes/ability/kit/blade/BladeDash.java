package me.stolyy.heroes.ability.kit.blade;

import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pokita's Primary ({@code type: bladedash}): Double Dash copied from KatanaDash with optional
 * offhand blade visual.
 */
public class BladeDash extends DoubleSlashDash {
    private final int windowTicks;
    private final int recastGapTicks;
    private final String offhandHero;
    private final String offhandTexture;
    private final Set<UUID> firstHits = new HashSet<>();

    private int dashesUsed;
    private int windowEndsAt;
    private int recastFrom;
    private int offhandSyncTick;

    public BladeDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.windowTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_window") * 20);
        this.recastGapTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_delay") * 20);
        ConfigurationSection offhandSec = this.config.getConfigurationSection("offhand_model");
        this.offhandHero = offhandSec != null ? Configs.requireString(offhandSec, "hero") : null;
        this.offhandTexture = offhandSec != null ? Configs.requireString(offhandSec, "texture") : null;
    }

    /** Refreshes the hero's optional offhand blade visual. */
    void syncOffhand(Hero hero) {
        if (offhandHero == null || offhandTexture == null) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning()) return;
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq == null) return;
        ItemStack item = ItemBuilder.from(Material.STICK)
                .name(GameConfigManager.getMessage("ability.blade.offhand-item"))
                .unbreakable(true)
                .modelData(offhandHero, offhandTexture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
        eq.setItemInOffHand(item);
    }

    private void clearOffhand(Hero hero) {
        if (offhandHero == null || offhandTexture == null) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) {
            eq.setItemInOffHand(null);
        }
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null) syncOffhand(hero);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return dashesUsed == 0 && super.canUse(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        int now = Bukkit.getCurrentTick();
        return dashesUsed == 1 && currentDash == null && now >= recastFrom && now <= windowEndsAt;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        dashesUsed = 2;
        launch(hero, false);
        return true;
    }

    @Override
    public void perform(Hero hero) {
        firstHits.clear();
        dashesUsed = 1;
        launch(hero, true);
    }

    private void launch(Hero hero, boolean right) {
        super.perform(hero);
        LivingEntity self = hero.getController().getEntity();
        if (right) self.swingMainHand();
        else self.swingOffHand();
    }

    @Override
    protected void onDashEnd(Hero hero) {
        int now = Bukkit.getCurrentTick();
        if (dashesUsed == 1) {
            recastFrom = now + recastGapTicks;
            windowEndsAt = now + windowTicks;
        } else if (dashesUsed == 2) {
            finish(hero);
        }
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (++offhandSyncTick >= 10) {
            offhandSyncTick = 0;
            syncOffhand(hero);
        }
        if (dashesUsed == 1 && currentDash == null) {
            if (Bukkit.getCurrentTick() > windowEndsAt) {
                finish(hero);
                return;
            }
            Controller c = hero.getController();
            if (Bukkit.getCurrentTick() % 4 == 0) {
                double left = Math.max(0, windowEndsAt - Bukkit.getCurrentTick()) / 20.0;
                c.sendActionBar(GameConfigManager.getMessage("ability.blade.dash-again",
                        Map.of("seconds", String.format("%.1f", left))));
            }
        }
    }

    private void finish(Hero hero) {
        dashesUsed = 0;
        firstHits.clear();
        resolveCooldown(hero);
    }

    @Override
    protected boolean isDoubleSlash(LivingEntity victim) {
        if (dashesUsed == 2) return firstHits.remove(victim.getUniqueId());
        firstHits.add(victim.getUniqueId());
        return false;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        dashesUsed = 0;
        firstHits.clear();
        clearOffhand(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        dashesUsed = 0;
        firstHits.clear();
        clearOffhand(hero);
    }
}
