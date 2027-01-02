package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.progression.HeroProgress;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Per-hero info sheet: stats, abilities, passives, direct select/purchase, and skin picker. */
public class HeroInfoGUI extends GUI {
    private static final int SLOT_HEAD = 4;
    private static final int SLOT_PRIMARY = 20;
    private static final int SLOT_SECONDARY = 22;
    private static final int SLOT_SMASH = 24;
    private static final int PASSIVE_ROW_START = 28;
    private static final int PASSIVE_ROW_END = 34;
    private static final int SLOT_BACK = 45;
    private static final int SLOT_PRACTICE = 49;
    private static final int SLOT_COSMETICS = 53;

    private final String heroName;
    private final @Nullable GUI returnTo;

    public HeroInfoGUI(Player player, String heroName, @Nullable GUI returnTo) {
        super(player, 54, HeroConfig.formatName(heroName));
        this.heroName = heroName;
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        YamlConfiguration cfg = HeroConfig.getConfig(heroName);
        PlayerStats stats = PlayerStatsManager.getStats(player);
        boolean unlocked = HeroManager.isHeroUnlockedFor(player, heroName);

        List<Component> lore = new ArrayList<>();
        String description = cfg.getString("description", "");
        if (!description.isEmpty()) {
            lore.add(Component.text(description, NamedTextColor.GRAY));
        }
        lore.add(HeroItems.levelProgressLine(player, heroName));

        int kills = 0, wins = 0, losses = 0, deaths = 0;
        for (GameMode mode : List.of(GameMode.ONE_V_ONE, GameMode.TWO_V_TWO)) {
            HeroProgress progress = stats.getModeStats(mode).getHeroStats(heroName);
            kills += progress.totals().kills();
            wins += progress.wins();
            losses += progress.losses();
            deaths += progress.deaths();
        }
        HeroProgress custom = stats.getModeStats(GameMode.CUSTOM).getHeroStats(heroName);
        lore.add(GuiText.component("gui.hero-info.head-stats-kd", "kills", kills, "deaths", deaths));
        lore.add(GuiText.component("gui.hero-info.head-stats-wl", "wins", wins, "losses", losses));
        lore.add(GuiText.component("gui.hero-info.head-stats-custom", "count", custom.wins() + custom.losses()));
        lore.add(Component.empty());
        if (unlocked) {
            lore.add(GuiText.component("gui.hero-info.head-select-hint"));
        } else {
            lore.addAll(HeroItems.lockRequirementLore(heroName, "gui.hero.cost-purchase"));
        }

        ItemBuilder head = unlocked
                ? HeroItems.heroIcon(heroName)
                : ItemBuilder.from(Material.PAPER).modelData("gui", "heroes", "locked");
        inventoryItems.put(SLOT_HEAD, head
                .name(GuiText.component("gui.hero.selectable-name", "hero", HeroConfig.formatName(heroName)))
                .lore(lore)
                .build());

        // Each slot shows the item the hero holds for it in a game: the weapon in the viewer's skin,
        // and the ready look of the secondary, the ultimate and each passive.
        String assetHero = HeroConfig.assetKey(heroName);
        HeroSkin skin = Objects.requireNonNull(CosmeticManager.resolveEffectiveSkin(player, heroName),
                () -> "No skin resolves for hero '" + heroName + "'");
        inventoryItems.put(SLOT_PRIMARY, abilityItem(cfg, "primary", "gui.hero-info.primary-label",
                ItemBuilder.from(CosmeticManager.buildPrimaryItem(heroName, skin))));
        inventoryItems.put(SLOT_SECONDARY, abilityItem(cfg, "secondary", "gui.hero-info.secondary-label",
                ItemBuilder.from(Material.STICK).modelData(assetHero, "Secondary", "Ready")));
        inventoryItems.put(SLOT_SMASH, abilityItem(cfg, "smash", "gui.hero-info.smash-label",
                ItemBuilder.from(Material.STICK).modelData(assetHero, "Ultimate", "Ready")));

        int slot = PASSIVE_ROW_START;
        List<Map<?, ?>> passives = cfg.getMapList("abilities.passives");
        for (int i = 0; i < passives.size(); i++) {
            Map<?, ?> passive = passives.get(i);
            if (slot > PASSIVE_ROW_END) break;
            Object name = passive.get("name");
            if (name == null || name.toString().isEmpty()) continue;
            if (Boolean.FALSE.equals(passive.get("listed"))) continue; // another passive's description covers it

            List<Component> passiveLore = new ArrayList<>();
            Object desc = passive.get("description");
            if (desc != null && !desc.toString().isEmpty()) {
                passiveLore.add(Component.text(desc.toString(), NamedTextColor.GRAY));
            }
            passiveLore.addAll(AbilityLoreValues.passiveLines(heroName, i, passive));
            passiveLore.add(GuiText.component("gui.hero-info.passive-label"));
            inventoryItems.put(slot, ItemBuilder.from(Material.PAPER)
                    .name(GuiText.component("gui.hero-info.passive-name", "name", name))
                    .lore(passiveLore)
                    .modelData("gui", "passive", passiveModel(passive.get("activation")))
                    .build());
            slot += 2;
        }

        inventoryItems.put(SLOT_BACK, backItem());
        inventoryItems.put(SLOT_PRACTICE, ItemBuilder.from(Material.TARGET)
                .name(GuiText.component("gui.hero-info.practice-name"))
                .lore(GuiText.lore("gui.hero-info.practice-lore"))
                .build());
        inventoryItems.put(SLOT_COSMETICS, ItemBuilder.from(Material.PAINTING)
                .name(GuiText.component("gui.hero-info.cosmetics-name"))
                .lore(GuiText.lore("gui.hero-info.cosmetics-lore"))
                .modelData("gui", "hero-info", "cosmetics")
                .build());
    }

    /** The in-game passive card's ready model for a passive with this {@code activation} (none = a ticking passive). */
    private static String passiveModel(@Nullable Object activation) {
        if (activation == null || activation.toString().equalsIgnoreCase("TICK")) return "passive";
        return "passive-" + activation.toString().toLowerCase(Locale.ROOT);
    }

    private ItemStack abilityItem(YamlConfiguration cfg, String slot, String labelKey, ItemBuilder look) {
        ConfigurationSection ability = Configs.requireSection(cfg, "abilities." + slot);
        String name = Configs.requireString(ability, "name");
        String description = ability.getString("description", "");
        List<Component> lore = new ArrayList<>();
        if (!description.isEmpty()) lore.add(Component.text(description, NamedTextColor.GRAY));
        lore.addAll(AbilityLoreValues.lines(heroName, slot, ability));
        lore.add(GuiText.component(labelKey));
        return look
                .name(GuiText.component("gui.hero-info.active-name", "name", name))
                .lore(lore)
                .build();
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        switch (event.getSlot()) {
            case SLOT_HEAD -> {
                if (HeroManager.isHeroUnlockedFor(player, heroName)) {
                    HeroItems.select(player, heroName);
                } else if (HeroItems.tryUnlock(player, heroName)) {
                    populate();
                    update();
                }
            }
            case SLOT_COSMETICS -> GUIManager.open(player, new SkinSelectGUI(player, heroName, this));
            case SLOT_PRACTICE -> {
                GUIManager.close(player);
                PracticeManager.practiceAs(player, heroName);
            }
            case SLOT_BACK -> back();
        }
    }

    private void back() {
        if (returnTo != null) GUIManager.open(player, returnTo);
        else GUIManager.close(player);
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
