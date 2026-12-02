package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.CompositeAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Redpool's secondary slot: {@link Chimichanga} ({@code chimichanga}) with the deagles out,
 * {@link ThroughMyself} ({@code through_myself}) with the katanas. Each keeps its own cooldown; the slot shows
 * whichever one is in his hands.
 */
public class RedpoolSecondary extends CompositeAbility {
    private static final Key GRENADE_LOOK = Key.key("minecraft", "redpool_chimichanga");
    private static final Key KATANA_LOOK = Key.key("minecraft", "deadpool_katana");

    private final Chimichanga sticky; // the deagle-stance half (was the Sticky Grenade)
    private final ThroughMyself through;
    private int age;

    public RedpoolSecondary(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.sticky = addChild(new Chimichanga(Configs.requireSection(this.config, "chimichanga"), skin));
        this.through = addChild(new ThroughMyself(Configs.requireSection(this.config, "through_myself"), skin));
    }

    private BaseAbility active(Hero hero) {
        return RedpoolStance.katanas(hero) ? through : sticky;
    }

    void shotFired(Hero hero, Location start, Vector dir, double range) {
        // nothing to shoot any more (the Sticky Grenade could be shot to set it off)
    }

    @Override
    public Cooldown getDisplayCooldown(Hero hero) {
        return active(hero).getCooldownObject();
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false)) return false;
        return active(hero).canExecute(hero);
    }

    @Override
    public void perform(Hero hero) {
        active(hero).execute(hero);
        paint(hero);
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (++age % 2 == 0) paint(hero); // a respawn rebuilds the slot
    }

    /** The slot looks like what's in his hands: a grenade, or a katana. */
    private void paint(Hero hero) {
        Controller c = hero.getController();
        if (c == null || !c.isPlayer()) return;
        ItemStack slot = c.getInventoryItem(CosmeticManager.SLOT_SECONDARY);
        if (slot == null || slot.getType().isAir()) return;
        boolean blades = RedpoolStance.katanas(hero);
        BaseAbility a = blades ? through : sticky;
        Key key = blades ? KATANA_LOOK : GRENADE_LOOK;
        if (!key.equals(slot.getData(DataComponentTypes.ITEM_MODEL))) slot.setData(DataComponentTypes.ITEM_MODEL, key);
        boolean ready = a.getCooldownObject().isReady((int) hero.getEnergy().getCurrentEnergy());
        Component label = Component.text(a.getName(), blades ? NamedTextColor.RED : NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, ready);
        if (!label.equals(slot.getData(DataComponentTypes.CUSTOM_NAME))) slot.setData(DataComponentTypes.CUSTOM_NAME, label);
        Boolean glint = slot.getData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE);
        if (glint == null || glint != ready) slot.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, ready);
    }
}
