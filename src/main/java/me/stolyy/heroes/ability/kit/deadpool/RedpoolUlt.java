package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Redpool's ult (SMASH): {@link NotDeadYet} ({@code not_dead_yet}) with the deagles out, {@link Kebab}
 * ({@code kebab}) with the katanas. This ability's own {@code cooldown} is the shared charge; the slot is named
 * after the one the stance would fire.
 */
public class RedpoolUlt extends BaseAbility {
    private final NotDeadYet notDeadYet;
    private final Kebab kebab;
    private final List<BaseAbility> ults;
    private @Nullable BaseAbility picked;
    private int age;

    public RedpoolUlt(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.notDeadYet = new NotDeadYet(sub("not_dead_yet"), skin);
        this.kebab = new Kebab(sub("kebab"), skin);
        this.ults = List.of(notDeadYet, kebab);
    }

    /** One of them as an ability of its own (no charge of its own - this one holds the ult's charge). */
    private MemoryConfiguration sub(String key) {
        ConfigurationSection src = Configs.requireSection(this.config, key);
        MemoryConfiguration c = new MemoryConfiguration();
        for (String k : src.getKeys(true)) {
            Object v = src.get(k);
            if (!(v instanceof ConfigurationSection)) c.set(k, v);
        }
        c.set("type", "SECONDARY");
        if (!c.contains("cooldown")) c.set("cooldown", 0.0);
        return c;
    }

    NotDeadYet notDeadYet() {
        return notDeadYet;
    }

    private BaseAbility current(Hero hero) {
        return RedpoolStance.katanas(hero) ? kebab : notDeadYet;
    }

    /** One of them is still going (or winding up). */
    boolean busy() {
        for (BaseAbility u : ults) {
            if (u.isWindingUp() || (u instanceof ActiveAbility a && a.isActive())) return true;
        }
        return false;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !busy();
    }

    @Override
    protected void onCast(Hero hero) {
        picked = current(hero);
    }

    @Override
    protected long activeDurationFor(Hero hero) {
        return picked instanceof DeadpoolUlt.Picked p ? p.ultLengthMs() : activeDuration;
    }

    @Override
    public void perform(Hero hero) {
        BaseAbility ult = picked != null ? picked : current(hero);
        picked = ult;
        ult.execute(hero);
        paint(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        age++;
        for (BaseAbility u : ults) u.tick(hero);
        if (age % 2 == 0) paint(hero);
    }

    private void paint(Hero hero) {
        Controller c = hero.getController();
        if (c == null || !c.isPlayer()) return;
        ItemStack slot = c.getInventoryItem(CosmeticManager.SLOT_SMASH);
        if (slot == null || slot.getType().isAir()) return;
        BaseAbility ult = busy() && picked != null ? picked : current(hero);
        Component label = Component.text("Ult: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                .append(Component.text(ult.getName(), ult == kebab ? NamedTextColor.RED : NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        if (!label.equals(slot.getData(DataComponentTypes.CUSTOM_NAME))) slot.setData(DataComponentTypes.CUSTOM_NAME, label);
    }

    @Override
    public boolean isIndependent() {
        for (BaseAbility u : ults) if (u.isIndependent()) return true;
        return false;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        for (BaseAbility u : ults) u.onDeath(hero);
        picked = null;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        for (BaseAbility u : ults) u.onOwnerLost(hero);
        picked = null;
    }
}
