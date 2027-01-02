package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Where a player turns unlocked heroes on or off for Random Hero. Heroes that are on glow. */
public class RandomHeroPoolGUI extends GUI {
    private static final int SIZE = 54;
    private static final int MAX_CONTENT_SLOTS = 45;
    private static final int SLOT_ALL_ON = 47;
    private static final int SLOT_BACK = 49;
    private static final int SLOT_ALL_OFF = 51;

    private final GUI returnTo;
    private final List<String> heroNames;
    private final Map<Integer, String> slotToHero = new HashMap<>();

    public RandomHeroPoolGUI(Player player, GUI returnTo) {
        super(player, SIZE, GuiText.raw("gui.random-pool.title"));
        this.returnTo = returnTo;
        this.heroNames = HeroManager.eligibleRandomHeroes(player).stream()
                .sorted(Comparator.comparing(HeroConfig::formatName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (heroNames.size() > MAX_CONTENT_SLOTS) {
            throw new IllegalStateException("Random Hero menu has room for " + MAX_CONTENT_SLOTS
                    + " heroes, got " + heroNames.size());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_BACK) {
            GUIManager.open(player, returnTo);
            return;
        }
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (slot == SLOT_ALL_ON) {
            stats.randomExcludedHeroes().clear();
        } else if (slot == SLOT_ALL_OFF) {
            heroNames.forEach(name -> stats.randomExcludedHeroes().add(name.toLowerCase(Locale.ROOT)));
        } else {
            String heroName = slotToHero.get(slot);
            if (heroName == null) return;
            stats.toggleRandomExcludedHero(heroName);
        }
        playClick();
        populate();
        update();
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToHero.clear();
        Set<String> excluded = PlayerStatsManager.getStats(player).randomExcludedHeroes();
        int slot = 0;
        for (String heroName : heroNames) {
            boolean on = !excluded.contains(heroName.toLowerCase(Locale.ROOT));
            String key = on ? "gui.random-pool.on" : "gui.random-pool.off";
            ItemStack icon = HeroItems.heroHead(heroName,
                    GuiText.component(key + "-name", "hero", HeroConfig.formatName(heroName)),
                    GuiText.lore(key + "-lore"));
            if (on) highlightItem(icon);
            inventoryItems.put(slot, icon);
            slotToHero.put(slot, heroName);
            slot++;
        }
        inventoryItems.put(SLOT_ALL_ON, ItemBuilder.from(Material.LIME_DYE)
                .name(GuiText.component("gui.random-pool.all-on-name"))
                .lore(GuiText.lore("gui.random-pool.all-on-lore"))
                .build());
        inventoryItems.put(SLOT_BACK, backItem());
        inventoryItems.put(SLOT_ALL_OFF, ItemBuilder.from(Material.RED_DYE)
                .name(GuiText.component("gui.random-pool.all-off-name"))
                .lore(GuiText.lore("gui.random-pool.all-off-lore"))
                .build());
    }
}
