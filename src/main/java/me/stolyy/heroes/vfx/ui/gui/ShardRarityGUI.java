package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ShardKind;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.progression.SkinShards.CombineRecipe;
import me.stolyy.heroes.progression.SkinShards.CombineSpec;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.visual.LobbyScoreboard;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Per-rarity Skin Shards menu (5 rows / 45 slots) for Rare or Legendary shards:
 * <ul>
 *   <li>Row 2 (slots 11–15): Random Shard → Convert (2→1) → Hero Selection Shard → Convert (2→1) → Skin Selection Shard</li>
 *   <li>Row 3 (slots 20, 22, 24, Rare only): under each shard, upgrade 2 of it → 1 Legendary of the same kind</li>
 *   <li>Row 4 (slot 31): Skin Pool viewer (opens {@link ShardPoolGUI})</li>
 *   <li>Row 5 (slot 40): Back to {@link ShardsGUI}</li>
 * </ul>
 */
public class ShardRarityGUI extends GUI {
    private static final int SLOT_RANDOM = 11;
    private static final int SLOT_TO_HERO = 12;
    private static final int SLOT_HERO_SELECT = 13;
    private static final int SLOT_TO_SKIN = 14;
    private static final int SLOT_SKIN_SELECT = 15;
    private static final int SLOT_UPGRADE_RANDOM = 20;
    private static final int SLOT_UPGRADE_HERO = 22;
    private static final int SLOT_UPGRADE_SKIN = 24;
    private static final int SLOT_POOL = 31;
    private static final int SLOT_BACK = 40;

    private final Rarity rarity;
    private final @Nullable GUI returnTo;

    public ShardRarityGUI(Player player, Rarity rarity, @Nullable GUI returnTo) {
        super(player, 45, GuiText.raw("gui.shards.rarity-menu-title",
                "rarity", SkinShards.formatRarity(rarity)));
        this.rarity = rarity;
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);
        int poolSize = SkinShards.eligiblePool(player, rarity).size();

        inventoryItems.put(SLOT_RANDOM, shardItem(stats, ShardKind.RANDOM, poolSize));
        inventoryItems.put(SLOT_TO_HERO, convertItem(stats, CombineRecipe.TO_HERO_SELECT));
        inventoryItems.put(SLOT_HERO_SELECT, shardItem(stats, ShardKind.HERO_SELECT, poolSize));
        inventoryItems.put(SLOT_TO_SKIN, convertItem(stats, CombineRecipe.TO_SKIN_SELECT));
        inventoryItems.put(SLOT_SKIN_SELECT, shardItem(stats, ShardKind.SKIN_SELECT, poolSize));

        if (rarity.next() != null) {
            inventoryItems.put(SLOT_UPGRADE_RANDOM, upgradeItem(stats, CombineRecipe.UPGRADE_RANDOM));
            inventoryItems.put(SLOT_UPGRADE_HERO, upgradeItem(stats, CombineRecipe.UPGRADE_HERO_SELECT));
            inventoryItems.put(SLOT_UPGRADE_SKIN, upgradeItem(stats, CombineRecipe.UPGRADE_SKIN_SELECT));
        }

        inventoryItems.put(SLOT_POOL, poolItem(poolSize));
        inventoryItems.put(SLOT_BACK, backItem());
    }

    private ItemStack shardItem(PlayerStats stats, ShardKind kind, int poolSize) {
        String rarityKey = rarity.name().toLowerCase(Locale.ROOT);
        int count = stats.getShardCount(kind, rarity);
        String nameKey = switch (kind) {
            case RANDOM -> "gui.shards.rarity-" + rarityKey + "-name";
            case HERO_SELECT -> "gui.shards.hero-select-" + rarityKey + "-name";
            case SKIN_SELECT -> "gui.shards.skin-select-" + rarityKey + "-name";
        };
        String descKey = switch (kind) {
            case RANDOM -> "gui.shards.desc-random";
            case HERO_SELECT -> "gui.shards.desc-hero-select";
            case SKIN_SELECT -> "gui.shards.desc-skin-select";
        };
        String actionKey = switch (kind) {
            case RANDOM -> "gui.shards.consume-lore";
            case HERO_SELECT -> "gui.shards.open-hero-select-lore";
            case SKIN_SELECT -> "gui.shards.open-skin-select-lore";
        };

        List<Component> lore = new ArrayList<>(GuiText.lore(descKey, "rarity", SkinShards.formatRarity(rarity)));
        lore.add(Component.empty());
        lore.add(GuiText.component("gui.shards.owned-kind-lore",
                "count", count, "label", label(kind, rarity)));
        lore.add(GuiText.component("gui.shards.pool-lore", "pool", poolSize));
        lore.add(Component.empty());
        if (count <= 0) {
            lore.add(GuiText.component("gui.shards.none-lore"));
        } else if (poolSize <= 0) {
            lore.add(GuiText.component("gui.shards.empty-pool-lore"));
        } else {
            lore.add(GuiText.component(actionKey));
        }

        Component name = Component.empty()
                .append(GuiText.component(nameKey))
                .append(GuiText.component("gui.shards.count-suffix", "count", count));
        return ShardsGUI.crystalItem(
                ShardsGUI.crystalMaterial(rarity),
                ShardsGUI.crystalModel(rarity),
                name,
                lore,
                count > 0 && poolSize > 0);
    }

    private ItemStack convertItem(PlayerStats stats, CombineRecipe recipe) {
        CombineSpec spec = SkinShards.resolveCombine(recipe, rarity);
        int cost = SkinShards.COMBINE_COST;
        int have = stats.getShardCount(spec.fromKind(), spec.fromRarity());
        boolean affordable = have >= cost;
        String fromLabel = label(spec.fromKind(), spec.fromRarity());
        String toLabel = label(spec.toKind(), spec.toRarity());

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore-n", "n", cost, "input", fromLabel));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", toLabel));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", have));
        lore.add(Component.empty());
        lore.add(affordable
                ? GuiText.component("gui.shards.combine-click-lore")
                : GuiText.component("gui.shards.step-need-more-lore", "need", cost, "input", fromLabel));

        return ItemBuilder.from(affordable ? Material.SPECTRAL_ARROW : Material.ARROW)
                .name(GuiText.component("gui.shards.convert-name", "output", toLabel))
                .lore(lore)
                .enchantGlint(affordable)
                .build();
    }

    private ItemStack upgradeItem(PlayerStats stats, CombineRecipe recipe) {
        CombineSpec spec = SkinShards.resolveCombine(recipe, rarity);
        int cost = SkinShards.COMBINE_COST;
        int have = stats.getShardCount(spec.fromKind(), spec.fromRarity());
        boolean affordable = have >= cost;
        String fromLabel = label(spec.fromKind(), spec.fromRarity());
        String toLabel = label(spec.toKind(), spec.toRarity());

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore-n", "n", cost, "input", fromLabel));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", toLabel));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", have));
        lore.add(Component.empty());
        lore.add(affordable
                ? GuiText.component("gui.shards.combine-click-lore")
                : GuiText.component("gui.shards.step-need-more-lore", "need", cost, "input", fromLabel));

        return ShardsGUI.crystalItem(
                ShardsGUI.crystalMaterial(spec.toRarity()),
                ShardsGUI.crystalModel(spec.toRarity()),
                GuiText.component("gui.shards.upgrade-name", "output", toLabel),
                lore,
                affordable);
    }

    private ItemStack poolItem(int poolSize) {
        String rarityName = SkinShards.formatRarity(rarity);
        List<Component> lore = new ArrayList<>(GuiText.lore("gui.shards.pool-button-lore",
                "rarity", rarityName, "pool", poolSize));
        return ItemBuilder.from(Material.CLOCK)
                .name(GuiText.component("gui.shards.pool-button-name", "rarity", rarityName))
                .lore(lore)
                .build();
    }

    private static String label(ShardKind kind, Rarity rarity) {
        return SkinShards.formatRarity(rarity) + " " + kind.displayName();
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        switch (slot) {
            case SLOT_BACK -> {
                playClick();
                if (returnTo != null) GUIManager.open(player, returnTo);
                else GUIManager.close(player);
            }
            case SLOT_POOL -> {
                playClick();
                GUIManager.open(player, new ShardPoolGUI(player, rarity, this));
            }
            case SLOT_TO_HERO -> combine(CombineRecipe.TO_HERO_SELECT);
            case SLOT_TO_SKIN -> combine(CombineRecipe.TO_SKIN_SELECT);
            // combine() ignores these in the Legendary menu, where the slots are empty.
            case SLOT_UPGRADE_RANDOM -> combine(CombineRecipe.UPGRADE_RANDOM);
            case SLOT_UPGRADE_HERO -> combine(CombineRecipe.UPGRADE_HERO_SELECT);
            case SLOT_UPGRADE_SKIN -> combine(CombineRecipe.UPGRADE_SKIN_SELECT);
            case SLOT_RANDOM -> openOrConsume(ShardKind.RANDOM);
            case SLOT_HERO_SELECT -> openOrConsume(ShardKind.HERO_SELECT);
            case SLOT_SKIN_SELECT -> openOrConsume(ShardKind.SKIN_SELECT);
        }
    }

    private void combine(CombineRecipe recipe) {
        CombineSpec spec = SkinShards.resolveCombine(recipe, rarity);
        if (spec == null) return;
        String fromLabel = label(spec.fromKind(), spec.fromRarity());
        String toLabel = label(spec.toKind(), spec.toRarity());
        if (!SkinShards.combine(player, recipe, rarity)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.combine-insufficient",
                    Map.of("input", fromLabel)));
            return;
        }
        playConfirm();
        player.sendMessage(GameConfigManager.getMessage("shards.combined", Map.of(
                "input", fromLabel,
                "output", toLabel)));
        LobbyScoreboard.refresh(player);
        populate();
        update();
    }

    private void openOrConsume(ShardKind kind) {
        if (ShardsGUI.outsideLobby(player)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.lobby-only"));
            return;
        }
        if (kind == ShardKind.RANDOM) {
            consumeRandom();
            return;
        }
        PlayerStats stats = PlayerStatsManager.getStats(player);
        String rarityName = SkinShards.formatRarity(rarity);
        if (stats.getShardCount(kind, rarity) <= 0) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.none-kind", Map.of(
                    "rarity", rarityName,
                    "kind", kind.displayName())));
            return;
        }
        if (SkinShards.eligiblePool(player, rarity).isEmpty()) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.empty-pool", Map.of("rarity", rarityName)));
            return;
        }
        GUI picker = kind == ShardKind.HERO_SELECT
                ? new ShardHeroSelectGUI(player, rarity, this)
                : new ShardSkinSelectGUI(player, rarity, this);
        GUIManager.open(player, picker);
    }

    private void consumeRandom() {
        SkinShards.ConsumeResult result = SkinShards.consumeRandom(player, rarity);
        String rarityName = SkinShards.formatRarity(rarity);
        switch (result.failure()) {
            case NO_SHARDS -> {
                playError();
                player.sendMessage(GameConfigManager.getMessage("shards.none", Map.of("rarity", rarityName)));
            }
            case EMPTY_POOL -> {
                playError();
                player.sendMessage(GameConfigManager.getMessage("shards.empty-pool", Map.of("rarity", rarityName)));
            }
            case NONE -> ShardsGUI.announceWon(player, result.won(), rarity);
        }
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
