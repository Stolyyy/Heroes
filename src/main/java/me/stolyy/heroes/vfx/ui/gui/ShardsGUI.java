package me.stolyy.heroes.vfx.ui.gui;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ShardKind;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.visual.LobbyScoreboard;
import net.kyori.adventure.key.Key;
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
 * Top-level Skin Shards hub (5 rows / 45 slots):
 * <ul>
 *   <li>Slot 10: Broken Skin Shards (click to forge 10 into 1 Random Rare Shard)</li>
 *   <li>Slot 13: Rare Skin Shards (opens {@link ShardRarityGUI} for Rare)</li>
 *   <li>Slot 16: Legendary Skin Shards (opens {@link ShardRarityGUI} for Legendary)</li>
 *   <li>Slot 31: Owned Skins (X / Y) gallery (opens {@link SkinGalleryGUI})</li>
 *   <li>Slot 40: Back / Close</li>
 * </ul>
 */
@SuppressWarnings("UnstableApiUsage")
public class ShardsGUI extends GUI {
    private static final int SLOT_BROKEN = 10;
    private static final int SLOT_RARE = 13;
    private static final int SLOT_LEGENDARY = 16;
    private static final int SLOT_OWNED_SKINS = 31;
    private static final int SLOT_BACK = 40;

    static final String MODEL_BROKEN = "shards_crystal_normal";
    static final String MODEL_RARE = "shards_crystal_rare";
    static final String MODEL_LEGENDARY = "shards_crystal_legendary";

    private final @Nullable GUI returnTo;

    public ShardsGUI(Player player, @Nullable GUI returnTo) {
        super(player, 45, GuiText.raw("gui.shards.title"));
        this.returnTo = returnTo;
    }

    /** Closes the menu and plays Crack the Shard; the chat line lands when the card is revealed (or skipped). */
    static void announceWon(Player player, SkinShards.PoolEntry won, Rarity rarity) {
        GUIManager.close(player);
        LobbyScoreboard.refresh(player);
        me.stolyy.heroes.vfx.killeffect.ShardPullAnimation.play(player, won.heroId(), won.skin(), rarity,
                () -> player.sendMessage(GameConfigManager.getMessage("shards.consumed", Map.of(
                        "skin", won.skin().getDisplayName(),
                        "hero", HeroConfig.formatName(won.heroId()),
                        "rarity", SkinShards.formatRarity(rarity)))));
    }

    /** True when {@code player} is in a game or in practice: the menu still opens there, but no shard does. */
    static boolean outsideLobby(Player player) {
        return GameManager.isPlayerInGame(player) || PracticeManager.isPracticing(player);
    }

    /**
     * A shard is opened only by a player who is free in the lobby, where the unlock animation plays.
     * For the hero and skin pickers: returns true, after closing the menu and telling them, when
     * {@code player} is in a game or in practice.
     */
    public static boolean refuseOutsideLobby(Player player) {
        if (!outsideLobby(player)) return false;
        player.closeInventory();
        player.sendMessage(GameConfigManager.getMessage("shards.lobby-only"));
        return true;
    }

    static String crystalModel(Rarity rarity) {
        return rarity == Rarity.RARE ? MODEL_RARE : MODEL_LEGENDARY;
    }

    static Material crystalMaterial(Rarity rarity) {
        return rarity == Rarity.RARE ? Material.PRISMARINE_SHARD : Material.AMETHYST_SHARD;
    }

    static ItemStack crystalItem(Material material, String modelKey, Component name, List<Component> lore, boolean glint) {
        ItemStack item = ItemBuilder.from(material)
                .name(name)
                .lore(lore)
                .enchantGlint(glint)
                .build();
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", modelKey));
        return item;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);

        inventoryItems.put(SLOT_BROKEN, brokenItem(stats));
        inventoryItems.put(SLOT_RARE, rarityHubItem(stats, Rarity.RARE));
        inventoryItems.put(SLOT_LEGENDARY, rarityHubItem(stats, Rarity.LEGENDARY));
        inventoryItems.put(SLOT_OWNED_SKINS, ownedSkinsItem(stats));
        inventoryItems.put(SLOT_BACK, returnTo != null
                ? backItem()
                : ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.close")).build());
    }

    private ItemStack brokenItem(PlayerStats stats) {
        int count = stats.getBrokenShards();
        int need = SkinShards.BROKEN_PER_RARE;
        boolean canForge = count >= need;

        List<Component> lore = new ArrayList<>(GuiText.lore("gui.shards.broken-lore", "need", need));
        lore.add(Component.empty());
        lore.add(GuiText.component("gui.shards.broken-owned-lore", "count", count));
        lore.add(GuiText.component(canForge ? "gui.shards.broken-forge-lore" : "gui.shards.broken-progress-lore",
                "have", count % need, "need", need));

        Component name = Component.empty()
                .append(GuiText.component("gui.shards.broken-name"))
                .append(GuiText.component("gui.shards.count-suffix", "count", count));
        return crystalItem(Material.ECHO_SHARD, MODEL_BROKEN, name, lore, canForge);
    }

    private ItemStack rarityHubItem(PlayerStats stats, Rarity rarity) {
        String key = rarity.name().toLowerCase(Locale.ROOT);
        int random = stats.getShardCount(ShardKind.RANDOM, rarity);
        int heroSel = stats.getShardCount(ShardKind.HERO_SELECT, rarity);
        int skinSel = stats.getShardCount(ShardKind.SKIN_SELECT, rarity);
        int total = random + heroSel + skinSel;
        int pool = SkinShards.eligiblePool(player, rarity).size();

        List<Component> lore = new ArrayList<>(GuiText.lore("gui.shards.hub-" + key + "-lore"));
        lore.add(Component.empty());
        lore.add(GuiText.component("gui.shards.hub-owned-random", "count", random));
        lore.add(GuiText.component("gui.shards.hub-owned-hero", "count", heroSel));
        lore.add(GuiText.component("gui.shards.hub-owned-skin", "count", skinSel));
        lore.add(GuiText.component("gui.shards.pool-lore", "pool", pool));
        lore.add(Component.empty());
        lore.add(GuiText.component("gui.shards.hub-open-lore", "rarity", SkinShards.formatRarity(rarity)));

        return crystalItem(
                crystalMaterial(rarity),
                crystalModel(rarity),
                GuiText.component("gui.shards.hub-" + key + "-name"),
                lore,
                total > 0);
    }

    private ItemStack ownedSkinsItem(PlayerStats stats) {
        List<SkinShards.PoolEntry> all = SkinGalleryGUI.everySkin();
        int owned = 0;
        for (SkinShards.PoolEntry e : all) {
            if (stats.ownsSkin(e.heroId(), e.skin().getId())) owned++;
        }
        List<Component> lore = new ArrayList<>(GuiText.lore("gui.shards.owned-skins-lore"));
        return ItemBuilder.from(Material.CLOCK)
                .name(GuiText.component("gui.shards.owned-skins-name", "owned", owned, "total", all.size()))
                .lore(lore)
                .build();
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
            case SLOT_BROKEN -> forgeBroken();
            case SLOT_RARE -> {
                playClick();
                GUIManager.open(player, new ShardRarityGUI(player, Rarity.RARE, this));
            }
            case SLOT_LEGENDARY -> {
                playClick();
                GUIManager.open(player, new ShardRarityGUI(player, Rarity.LEGENDARY, this));
            }
            case SLOT_OWNED_SKINS -> {
                playClick();
                GUIManager.open(player, new SkinGalleryGUI(player, this));
            }
        }
    }

    private void forgeBroken() {
        if (!SkinShards.forgeBroken(player)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.broken-not-enough",
                    Map.of("need", String.valueOf(SkinShards.BROKEN_PER_RARE))));
            return;
        }
        playConfirm();
        player.sendMessage(GameConfigManager.getMessage("shards.broken-forged",
                Map.of("need", String.valueOf(SkinShards.BROKEN_PER_RARE))));
        LobbyScoreboard.refresh(player);
        populate();
        update();
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
