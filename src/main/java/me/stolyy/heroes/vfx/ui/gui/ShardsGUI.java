package me.stolyy.heroes.vfx.ui.gui;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ShardKind;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.progression.SkinShards.CombineRecipe;
import me.stolyy.heroes.progression.SkinShards.CombineSpec;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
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
import java.util.Objects;

/**
 * Skin Shard ladder. The top row runs Broken Shards to Rare, Rare Hero Selection and Rare Skin Selection; the row
 * below repeats the chain for Legendary under the matching columns. Each {@link Step} arrow between two shards shows
 * its cost, glows when affordable and combines on click; each {@link Node} opens or picks as it always has.
 */
public class ShardsGUI extends GUI {
    private static final int SLOT_BACK = 35;

    /** How a shard with none owned is drawn, matching locked skins in {@link SkinSelectGUI}. */
    private static final Material EMPTY_MATERIAL = Material.GRAY_DYE;

    /**
     * One shard on the ladder and how it is drawn. The item model is the only art choice per kind: all three kinds
     * of a rarity share {@code shards_crystal_<rarity>} until distinct Hero and Skin Selection crystals exist.
     */
    private enum Node {
        BROKEN(1, null, null, Material.ECHO_SHARD, "shards_crystal_normal"),
        RARE(3, ShardKind.RANDOM, Rarity.RARE, Material.PRISMARINE_SHARD, "shards_crystal_rare"),
        RARE_HERO(5, ShardKind.HERO_SELECT, Rarity.RARE, Material.DIAMOND, "shards_crystal_rare"),
        RARE_SKIN(7, ShardKind.SKIN_SELECT, Rarity.RARE, Material.ENCHANTED_BOOK, "shards_crystal_rare"),
        LEGENDARY(21, ShardKind.RANDOM, Rarity.LEGENDARY, Material.AMETHYST_SHARD, "shards_crystal_legendary"),
        LEGENDARY_HERO(23, ShardKind.HERO_SELECT, Rarity.LEGENDARY, Material.NETHER_STAR, "shards_crystal_legendary"),
        LEGENDARY_SKIN(25, ShardKind.SKIN_SELECT, Rarity.LEGENDARY, Material.TOTEM_OF_UNDYING, "shards_crystal_legendary");

        final int slot;
        final @Nullable ShardKind kind;
        final @Nullable Rarity rarity;
        final Material material;
        final String itemModel;

        Node(int slot, @Nullable ShardKind kind, @Nullable Rarity rarity, Material material, String itemModel) {
            this.slot = slot;
            this.kind = kind;
            this.rarity = rarity;
            this.material = material;
            this.itemModel = itemModel;
        }

        int owned(PlayerStats stats) {
            return this == BROKEN ? stats.getBrokenShards() : stats.getShardCount(kind, rarity);
        }

        String nameKey() {
            if (this == BROKEN) return "gui.shards.broken-name";
            String rarityKey = rarity.name().toLowerCase(Locale.ROOT);
            return switch (kind) {
                case RANDOM -> "gui.shards.rarity-" + rarityKey + "-name";
                case HERO_SELECT -> "gui.shards.hero-select-" + rarityKey + "-name";
                case SKIN_SELECT -> "gui.shards.skin-select-" + rarityKey + "-name";
            };
        }

        /** Plain-text label for combine lore and chat, e.g. "Rare Hero Select". */
        String label() {
            if (this == BROKEN) return GuiText.raw("gui.shards.broken-input");
            return SkinShards.formatRarity(rarity) + " " + kind.displayName();
        }

        static @Nullable Node at(int slot) {
            for (Node node : values()) if (node.slot == slot) return node;
            return null;
        }
    }

    /** An arrow between two {@link Node}s. {@code recipe} is null for forging Broken Shards. */
    private enum Step {
        FORGE_BROKEN(2, Node.BROKEN, Node.RARE, null, null),
        RARE_TO_HERO(4, Node.RARE, Node.RARE_HERO, CombineRecipe.TO_HERO_SELECT, Rarity.RARE),
        RARE_HERO_TO_SKIN(6, Node.RARE_HERO, Node.RARE_SKIN, CombineRecipe.TO_SKIN_SELECT, Rarity.RARE),
        RARE_TO_LEGENDARY(12, Node.RARE, Node.LEGENDARY, CombineRecipe.UPGRADE_RARITY, Rarity.RARE),
        LEGENDARY_TO_HERO(22, Node.LEGENDARY, Node.LEGENDARY_HERO, CombineRecipe.TO_HERO_SELECT, Rarity.LEGENDARY),
        LEGENDARY_HERO_TO_SKIN(24, Node.LEGENDARY_HERO, Node.LEGENDARY_SKIN, CombineRecipe.TO_SKIN_SELECT, Rarity.LEGENDARY);

        final int slot;
        final Node from;
        final Node to;
        final @Nullable CombineRecipe recipe;
        final @Nullable Rarity rarity;

        Step(int slot, Node from, Node to, @Nullable CombineRecipe recipe, @Nullable Rarity rarity) {
            this.slot = slot;
            this.from = from;
            this.to = to;
            this.recipe = recipe;
            this.rarity = rarity;
        }

        int cost() {
            return recipe == null ? SkinShards.BROKEN_PER_RARE : SkinShards.COMBINE_COST;
        }

        static @Nullable Step at(int slot) {
            for (Step step : values()) if (step.slot == slot) return step;
            return null;
        }
    }

    static {
        // The ladder labels its arrows from the nodes; fail loudly at class load if they drift from the real recipes.
        for (Step step : Step.values()) {
            if (step.recipe == null) continue;
            CombineSpec spec = Objects.requireNonNull(SkinShards.resolveCombine(step.recipe, step.rarity),
                    () -> "No combine recipe for ladder step " + step);
            if (spec.fromKind() != step.from.kind || spec.fromRarity() != step.from.rarity
                    || spec.toKind() != step.to.kind || spec.toRarity() != step.to.rarity) {
                throw new IllegalStateException("Ladder step " + step + " does not match recipe " + spec);
            }
        }
    }

    private final @Nullable GUI returnTo;

    public ShardsGUI(Player player, @Nullable GUI returnTo) {
        super(player, 36, GuiText.raw("gui.shards.title"));
        this.returnTo = returnTo;
    }

    /** Closes the menu and plays Crack the Shard; the chat line lands when the card is revealed (or it's skipped). */
    static void announceWon(Player player, SkinShards.PoolEntry won, Rarity rarity) {
        GUIManager.close(player);
        me.stolyy.heroes.vfx.killeffect.ShardPullAnimation.play(player, won.heroId(), won.skin(), rarity,
                () -> player.sendMessage(GameConfigManager.getMessage("shards.consumed", Map.of(
                        "skin", won.skin().getDisplayName(),
                        "hero", HeroConfig.formatName(won.heroId()),
                        "rarity", SkinShards.formatRarity(rarity)))));
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);
        int rarePool = SkinShards.eligiblePool(player, Rarity.RARE).size();
        int legendaryPool = SkinShards.eligiblePool(player, Rarity.LEGENDARY).size();

        for (Node node : Node.values()) {
            ItemStack item = node == Node.BROKEN
                    ? brokenItem(stats)
                    : shardItem(stats, node, node.rarity == Rarity.RARE ? rarePool : legendaryPool);
            inventoryItems.put(node.slot, item);
        }
        for (Step step : Step.values()) {
            inventoryItems.put(step.slot, stepItem(stats, step));
        }
        inventoryItems.put(SLOT_BACK, backItem());
    }

    /** The node's item, grey with no crystal when none are owned, with the owned count in the name. */
    private static ItemStack nodeItem(Node node, int count, List<Component> lore) {
        Component name = Component.empty()
                .append(GuiText.component(node.nameKey()))
                .append(GuiText.component("gui.shards.count-suffix", "count", count));
        ItemStack item = ItemBuilder.from(count > 0 ? node.material : EMPTY_MATERIAL)
                .name(name)
                .lore(lore)
                .build();
        if (count > 0) {
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", node.itemModel));
        }
        return item;
    }

    private static ItemStack shardItem(PlayerStats stats, Node node, int poolSize) {
        int count = node.owned(stats);
        String actionKey = switch (node.kind) {
            case RANDOM -> "gui.shards.consume-lore";
            case HERO_SELECT -> "gui.shards.open-hero-select-lore";
            case SKIN_SELECT -> "gui.shards.open-skin-select-lore";
        };

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.pool-lore", "pool", poolSize));
        lore.add(Component.empty());
        if (count <= 0) {
            lore.add(GuiText.component("gui.shards.none-lore"));
        } else if (poolSize <= 0) {
            lore.add(GuiText.component("gui.shards.empty-pool-lore"));
        } else {
            lore.add(GuiText.component(actionKey));
        }
        return nodeItem(node, count, lore);
    }

    /** Broken Shards: one per finished game; clicking forges them, as the arrow beside them does. */
    private static ItemStack brokenItem(PlayerStats stats) {
        int count = Node.BROKEN.owned(stats);
        int need = SkinShards.BROKEN_PER_RARE;
        List<Component> lore = new ArrayList<>(GuiText.lore("gui.shards.broken-lore", "need", need));
        lore.add(Component.empty());
        lore.add(GuiText.component(count >= need ? "gui.shards.broken-forge-lore" : "gui.shards.broken-progress-lore",
                "have", count % need, "need", need));
        return nodeItem(Node.BROKEN, count, lore);
    }

    private static ItemStack stepItem(PlayerStats stats, Step step) {
        int have = step.from.owned(stats);
        int cost = step.cost();
        boolean affordable = have >= cost;

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore-n", "n", cost, "input", step.from.label()));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", step.to.label()));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", have));
        lore.add(Component.empty());
        lore.add(affordable
                ? GuiText.component("gui.shards.combine-click-lore")
                : GuiText.component("gui.shards.step-need-more-lore", "need", cost, "input", step.from.label()));

        return ItemBuilder.from(affordable ? Material.SPECTRAL_ARROW : Material.ARROW)
                .name(GuiText.component("gui.shards.step-name", "cost", cost))
                .lore(lore)
                .enchantGlint(affordable)
                .build();
    }

    /** True when {@code player} is in a game or in practice: the menu still opens there, but no shard does. */
    private static boolean outsideLobby(Player player) {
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

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_BACK) {
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }
        Step step = Step.at(slot);
        if (step != null) {
            if (step.recipe == null) forgeBroken();
            else combine(step);
            return;
        }
        Node node = Node.at(slot);
        if (node == null) return;
        if (node == Node.BROKEN) {
            forgeBroken();
            return;
        }
        // In a game or in practice the menu is for looking and combining: opening waits for the lobby.
        if (outsideLobby(player)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.lobby-only"));
            return;
        }
        switch (node) {
            case RARE, LEGENDARY -> consumeRandom(node.rarity);
            default -> openSelection(node.kind, node.rarity);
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
        populate();
        update();
    }

    private void combine(Step step) {
        if (!SkinShards.combine(player, step.recipe, step.rarity)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.combine-insufficient",
                    Map.of("input", step.from.label())));
            return;
        }
        playConfirm();
        player.sendMessage(GameConfigManager.getMessage("shards.combined", Map.of(
                "input", step.from.label(),
                "output", step.to.label())));
        populate();
        update();
    }

    private void consumeRandom(Rarity rarity) {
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
            case NONE -> announceWon(player, result.won(), rarity);
        }
    }

    private void openSelection(ShardKind kind, Rarity rarity) {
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

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
