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
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Deadpool's ult (SMASH). What's in the Bag of Tricks right now decides which one he gets, and using it moves the
 * bag on to the next item:
 * <ul>
 *   <li>Skullfire Grenade - {@link NotDeadYet} ({@code not_dead_yet})</li>
 *   <li>Chimichanga - {@link ChimichangaRain} ({@code chimichanga_rain})</li>
 *   <li>Katana - Maximum Effort, {@link DualKatanas} ({@code maximum_effort})</li>
 *   <li>Arm Rocket - {@link ArmAgeddon} ({@code arm_ageddon})</li>
 * </ul>
 * Anything else in the bag gets {@code fallback} (one of those section names). The ult slot is named after the one
 * that's up.
 * This ability's own {@code cooldown} is the ult's charge; the four sections are the ults themselves.
 */
public class DeadpoolUlt extends BaseAbility {
    /** A bag-picked ult: how long it keeps the ult slot busy. */
    interface Picked {
        long ultLengthMs();
    }

    private final NotDeadYet notDeadYet;
    private final ChimichangaRain rain;
    private final DualKatanas katanas;
    private final ArmAgeddon armageddon;
    private final List<BaseAbility> ults;
    private final String fallback;
    private @Nullable BaseAbility picked;
    private int age;

    public DeadpoolUlt(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.notDeadYet = new NotDeadYet(sub("not_dead_yet"), skin);
        this.rain = new ChimichangaRain(sub("chimichanga_rain"), skin);
        this.katanas = new DualKatanas(sub("maximum_effort"), skin);
        this.armageddon = new ArmAgeddon(sub("arm_ageddon"), skin);
        this.ults = List.of(notDeadYet, rain, katanas, armageddon);
        this.fallback = Configs.requireString(this.config, "fallback");
        byName(fallback); // a typo fails here, not mid-game
    }

    /** One of the four as an ability of its own (no charge of its own - this one holds the ult's charge). */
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

    /** The deagles are away: Arm-ageddon (no arms to hold them) or the katanas are out. */
    boolean gunsAway() {
        return armageddon.isActive() || katanas.isActive();
    }

    /** Maximum Effort's blades are out: Shift blocks instead of Gun Kick, and the secondary throws a katana. */
    boolean katanasOut() {
        return katanas.isActive();
    }

    boolean katanaThrow(Hero hero) {
        return katanas.throwKatana(hero);
    }

    boolean katanaThrowReady() {
        return katanas.throwReady();
    }

    private BaseAbility byName(String name) {
        return switch (name.toLowerCase()) {
            case "not_dead_yet" -> notDeadYet;
            case "chimichanga_rain" -> rain;
            case "maximum_effort" -> katanas;
            case "arm_ageddon" -> armageddon;
            default -> throw new IllegalStateException("deadpool ult fallback: there's no ult called '" + name + "'");
        };
    }

    private static @Nullable BagOfTricks.Item inBag(Hero hero) {
        return hero.findAbility(BagOfTricks.class).map(BagOfTricks::next).orElse(null);
    }

    /** The ult for what's in the bag right now. */
    private BaseAbility current(Hero hero) {
        BagOfTricks.Item item = inBag(hero);
        if (item == null) return byName(fallback);
        return switch (item) {
            case GRENADE -> notDeadYet;
            case CHIMICHANGA -> rain;
            case KATANA -> katanas;
            case ARM -> armageddon;
            default -> byName(fallback);
        };
    }

    /** One of them is still going (or still on its fuse). */
    private boolean busy() {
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

    /** The ult slot stays busy for as long as the picked ult runs. */
    @Override
    protected long activeDurationFor(Hero hero) {
        return picked instanceof Picked p ? p.ultLengthMs() : activeDuration;
    }

    @Override
    public void perform(Hero hero) {
        BaseAbility ult = picked != null ? picked : current(hero);
        picked = ult;
        if (!ult.execute(hero)) return;
        hero.findAbility(BagOfTricks.class).ifPresent(bag -> bag.advance(hero)); // the ult used it up
        paint(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        age++;
        for (BaseAbility u : ults) u.tick(hero);
        if (age % 2 == 0) paint(hero); // a respawn rebuilds the slot
    }

    /** The ult slot is named after the ult that's up (or the one that's going). */
    private void paint(Hero hero) {
        Controller c = hero.getController();
        if (c == null || !c.isPlayer()) return;
        ItemStack slot = c.getInventoryItem(CosmeticManager.SLOT_SMASH);
        if (slot == null || slot.getType().isAir()) return;
        boolean going = busy() && picked != null;
        BaseAbility ult = going ? picked : current(hero);
        BagOfTricks.Item item = inBag(hero);
        TextColor color = !going && item != null ? item.color : NamedTextColor.RED;
        Component label = Component.text("Ult: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                .append(Component.text(ult.getName(), color).decorate(TextDecoration.BOLD));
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
