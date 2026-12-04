package me.stolyy.heroes.ability.kit.redpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Redpool's {@code SELECTED} primary slot ({@code type: redpoolprimary}), switching between
 * {@link TwinDeagles} ({@code deagles}) and {@link KatanaDash} ({@code katanas}) via generic
 * {@link me.stolyy.heroes.ability.template.FormSwap}. Manages dual-wield off-hand cosmetic sync,
 * refuses stance swaps mid-ult, and holds the trigger with a status line while the chimichanga is
 * out ({@link #holdTrigger}).
 */
@SuppressWarnings("UnstableApiUsage")
public class RedpoolPrimary extends ProteanAbility {
    private static final String FORM_DEAGLES = "deagles";
    private static final String FORM_KATANAS = "katanas";

    private final String katanaTexture;
    private final SoundEffect katanaSound;
    private final SoundEffect gunsSound;
    private int syncTicks;
    private @Nullable String triggerHoldStatus;

    public RedpoolPrimary(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection katanasSec = Configs.requireSection(this.config, "forms." + FORM_KATANAS);
        this.katanaTexture = Configs.requireString(katanasSec, "held_texture");
        this.katanaSound = SoundEffect.optional(this.config, "visuals.katana_sound");
        this.gunsSound = SoundEffect.optional(this.config, "visuals.guns_sound");
    }

    static Optional<RedpoolPrimary> of(Hero hero) {
        return hero.findAbility(RedpoolPrimary.class);
    }

    @Nullable TwinDeagles deagles() {
        return form(FORM_DEAGLES) instanceof TwinDeagles d ? d : null;
    }

    boolean isKatanas(Hero hero) {
        return FORM_KATANAS.equals(currentFormKey(hero));
    }

    ItemStack katanaItem(Hero hero) {
        return ItemBuilder.from(Material.STICK)
                .name(GameConfigManager.getMessage("ability.redpool.katana-item"))
                .unbreakable(true)
                .modelData(hero.getName(), katanaTexture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    /**
     * Keeps the trigger dead for {@code ms} with {@code status} on the primary action bar: while
     * this slot's cooldown is in its active window, CooldownManager replaces the cooldown bar with
     * {@link #getActiveStatusText()} and the time left (Chimichanga's prompt and eat progress).
     */
    void holdTrigger(String status, long ms) {
        triggerHoldStatus = status;
        cooldown.start(ms);
    }

    void releaseTrigger() {
        triggerHoldStatus = null;
        cooldown.forceReady();
    }

    @Override
    public String getActiveStatusText() {
        return triggerHoldStatus;
    }

    @Override
    protected boolean canSwapForm(Hero hero) {
        return !NotDeadYet.isBusy(hero) && !Kebab.isBusy(hero);
    }

    @Override
    protected void onFormSwapped(Hero hero, BaseAbility previous, BaseAbility next) {
        Controller c = hero.getController();
        if (c == null) return;
        if (FORM_KATANAS.equals(currentFormKey(hero))) {
            katanaSound.play(c.getLocation(), c);
        } else {
            gunsSound.play(c.getLocation(), c);
        }
        LivingEntity self = c.getEntity();
        if (self != null) {
            self.getWorld().spawnParticle(Particle.SWEEP_ATTACK, c.getLocation().add(0, 1.1, 0), 1, 0, 0, 0, 0);
        }
    }

    @Override
    protected void syncHeldTexture(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning()) return;

        if (NotDeadYet.isHeadless(hero)) {
            TwinDeagles guns = deagles();
            if (guns != null) guns.syncGuns(hero);
            return;
        }

        if (isKatanas(hero)) {
            super.syncHeldTexture(hero);
            ItemStack main = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            if (main != null && !main.getType().isAir()) {
                main.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
            }
            EntityEquipment eq = c.getEntity().getEquipment();
            if (eq != null) {
                eq.setItemInOffHand(katanaItem(hero));
            }
        } else {
            TwinDeagles guns = deagles();
            if (guns != null) {
                guns.syncGuns(hero);
            } else {
                super.syncHeldTexture(hero);
            }
        }
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (++syncTicks < 10) return;
        syncTicks = 0;
        if (!isKatanas(hero) || hero.isRespawning() || NotDeadYet.isHeadless(hero)) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        EntityEquipment eq = self != null ? self.getEquipment() : null;
        if (eq != null && eq.getItemInOffHand().getType() != Material.STICK) {
            syncHeldTexture(hero);
        }
    }

    @Override
    protected void onCompositeDeath(Hero hero) {
        super.onCompositeDeath(hero);
        clearOffhand(hero);
        TwinDeagles guns = deagles();
        if (guns != null) guns.resync();
    }

    @Override
    protected void onCompositeOwnerLost(Hero hero) {
        super.onCompositeOwnerLost(hero);
        clearOffhand(hero);
    }

    private static void clearOffhand(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        EntityEquipment eq = self != null ? self.getEquipment() : null;
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) {
            eq.setItemInOffHand(null);
        }
    }
}
