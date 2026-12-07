package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.progression.KillEffectShardKind;
import me.stolyy.heroes.progression.KillEffectShards;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.progression.SkinShards.CombineRecipe;
import me.stolyy.heroes.progression.SkinShards.CombineSpec;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shard combine workbench: the top row forges Broken Shards into a Rare Skin Shard or a Kill Effect Shard, then one
 * row per skin rarity (Rare / Legendary), then a row combining Kill Effect Shards. Legendary intentionally has no
 * rarity-upgrade button.
 */
public class ShardCombineGUI extends GUI {
    private record SlotAction(CombineRecipe recipe, Rarity rarity) {}

    private static final int SLOT_BACK = 44;
    private static final int SLOT_FORGE = 3;
    private static final int SLOT_FORGE_KILL_EFFECT = 5;
    private static final int SLOT_KILL_EFFECT_HERO = 31;
    private static final int SLOT_KILL_EFFECT_CHOSEN = 34;

    private final @Nullable GUI returnTo;
    private final Map<Integer, SlotAction> actions = new HashMap<>();

    public ShardCombineGUI(Player player, @Nullable GUI returnTo) {
        super(player, 45, GuiText.raw("gui.shards.combine-title"));
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        actions.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);

        // Row 0: Broken Shards -> Rare Skin Shard, or -> Kill Effect Shard
        int broken = stats.getBrokenShards();
        inventoryItems.put(SLOT_FORGE, forgeItem(broken, SkinShards.BROKEN_PER_RARE,
                describe(Rarity.RARE, me.stolyy.heroes.progression.ShardKind.RANDOM.displayName()),
                "gui.shards.broken-forge-name", Material.ECHO_SHARD));
        inventoryItems.put(SLOT_FORGE_KILL_EFFECT, forgeItem(broken, KillEffectShards.BROKEN_COST,
                KillEffectShardKind.RANDOM.displayName(), "gui.shards.kill-effect-forge-name", Material.FIRE_CHARGE));

        // Row 1: Rare
        putCombine(10, stats, CombineRecipe.UPGRADE_RARITY, Rarity.RARE, Material.AMETHYST_SHARD);
        putCombine(13, stats, CombineRecipe.TO_HERO_SELECT, Rarity.RARE, Material.DIAMOND);
        putCombine(16, stats, CombineRecipe.TO_SKIN_SELECT, Rarity.RARE, Material.ENCHANTED_BOOK);

        // Row 2: Legendary (no rarity upgrade offered)
        putCombine(22, stats, CombineRecipe.TO_HERO_SELECT, Rarity.LEGENDARY, Material.NETHER_STAR);
        putCombine(25, stats, CombineRecipe.TO_SKIN_SELECT, Rarity.LEGENDARY, Material.TOTEM_OF_UNDYING);

        // Row 3: Kill Effect Shards -> Hero / Chosen Kill Effect Shard
        putKillEffectCombine(SLOT_KILL_EFFECT_HERO, stats, KillEffectShardKind.HERO, Material.BLAZE_POWDER);
        putKillEffectCombine(SLOT_KILL_EFFECT_CHOSEN, stats, KillEffectShardKind.CHOSEN, Material.DRAGON_BREATH);

        inventoryItems.put(SLOT_BACK, backItem());
    }

    /** A Broken Shard forge button: {@code need} Broken Shards make one {@code output}. */
    private static ItemStack forgeItem(int broken, int need, String output, String nameKey, Material enabledMat) {
        boolean canForge = broken >= need;
        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore-n", "n", need, "input", GuiText.raw("gui.shards.broken-input")));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", output));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", broken));
        lore.add(Component.empty());
        lore.add(GuiText.component(canForge ? "gui.shards.combine-click-lore" : "gui.shards.broken-need-more-lore",
                "need", need));
        return ItemBuilder.from(canForge ? enabledMat : Material.GRAY_DYE)
                .name(GuiText.component(nameKey))
                .lore(lore)
                .build();
    }

    private void putKillEffectCombine(int slot, PlayerStats stats, KillEffectShardKind to, Material enabledMat) {
        int cost = KillEffectShards.combineCost(to);
        int have = stats.getKillEffectShards(KillEffectShardKind.RANDOM);
        boolean canAfford = have >= cost;
        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore-n", "n", cost, "input", KillEffectShardKind.RANDOM.displayName()));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", to.displayName()));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", have));
        lore.add(Component.empty());
        lore.add(GuiText.component(canAfford ? "gui.shards.combine-click-lore" : "gui.shards.kill-effect-need-more-lore",
                "need", cost));
        inventoryItems.put(slot, ItemBuilder.from(canAfford ? enabledMat : Material.GRAY_DYE)
                .name(GuiText.component("gui.shards.kill-effect-combine-name", "kind", to.displayName()))
                .lore(lore)
                .build());
    }

    private void putCombine(int slot, PlayerStats stats, CombineRecipe recipe, Rarity rarity, Material enabledMat) {
        CombineSpec spec = SkinShards.resolveCombine(recipe, rarity);
        if (spec == null) return;

        int have = stats.getShardCount(spec.fromKind(), spec.fromRarity());
        boolean canAfford = have >= SkinShards.COMBINE_COST;

        String fromLabel = describe(spec.fromRarity(), spec.fromKind().displayName());
        String toLabel = describe(spec.toRarity(), spec.toKind().displayName());

        Component title = switch (recipe) {
            case UPGRADE_RARITY -> GuiText.component("gui.shards.combine-upgrade-name",
                    "from_rarity", SkinShards.formatRarity(spec.fromRarity()),
                    "to_rarity", SkinShards.formatRarity(spec.toRarity()));
            case TO_HERO_SELECT -> GuiText.component("gui.shards.combine-hero-name",
                    "rarity", SkinShards.formatRarity(rarity));
            case TO_SKIN_SELECT -> GuiText.component("gui.shards.combine-skin-name",
                    "rarity", SkinShards.formatRarity(rarity));
        };

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.combine-cost-lore", "input", fromLabel));
        lore.add(GuiText.component("gui.shards.combine-result-lore", "output", toLabel));
        lore.add(GuiText.component("gui.shards.combine-have-lore", "have", have));
        lore.add(Component.empty());
        lore.add(GuiText.component(canAfford
                ? "gui.shards.combine-click-lore"
                : "gui.shards.combine-need-more-lore"));

        ItemStack item = ItemBuilder.from(canAfford ? enabledMat : Material.GRAY_DYE)
                .name(title)
                .lore(lore)
                .build();
        inventoryItems.put(slot, item);
        actions.put(slot, new SlotAction(recipe, rarity));
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (ShardsGUI.refuseOutsideLobby(player)) return;
        int slot = event.getSlot();
        if (slot == SLOT_FORGE) {
            if (SkinShards.forgeBroken(player)) {
                playConfirm();
                player.sendMessage(GameConfigManager.getMessage("shards.broken-forged",
                        Map.of("need", String.valueOf(SkinShards.BROKEN_PER_RARE))));
            } else {
                playError();
                player.sendMessage(GameConfigManager.getMessage("shards.broken-not-enough",
                        Map.of("need", String.valueOf(SkinShards.BROKEN_PER_RARE))));
            }
            populate();
            update();
            return;
        }
        if (slot == SLOT_FORGE_KILL_EFFECT) {
            Map<String, String> vars = Map.of("need", String.valueOf(KillEffectShards.BROKEN_COST));
            if (KillEffectShards.forgeBroken(player)) {
                playConfirm();
                player.sendMessage(GameConfigManager.getMessage("shards.kill-effect-forged", vars));
            } else {
                playError();
                player.sendMessage(GameConfigManager.getMessage("shards.kill-effect-forge-not-enough", vars));
            }
            populate();
            update();
            return;
        }
        if (slot == SLOT_KILL_EFFECT_HERO || slot == SLOT_KILL_EFFECT_CHOSEN) {
            combineKillEffect(slot == SLOT_KILL_EFFECT_HERO ? KillEffectShardKind.HERO : KillEffectShardKind.CHOSEN);
            return;
        }
        if (slot == SLOT_BACK) {
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }

        SlotAction action = actions.get(slot);
        if (action == null) return;

        CombineSpec spec = SkinShards.resolveCombine(action.recipe(), action.rarity());
        if (spec == null) return;
        String fromLabel = describe(spec.fromRarity(), spec.fromKind().displayName());
        String toLabel = describe(spec.toRarity(), spec.toKind().displayName());

        if (!SkinShards.combine(player, action.recipe(), action.rarity())) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.combine-insufficient",
                    Map.of("input", fromLabel)));
            populate();
            update();
            return;
        }

        playConfirm();
        player.sendMessage(GameConfigManager.getMessage("shards.combined", Map.of(
                "input", fromLabel,
                "output", toLabel)));
        populate();
        update();
    }

    private void combineKillEffect(KillEffectShardKind to) {
        Map<String, String> vars = Map.of(
                "cost", String.valueOf(KillEffectShards.combineCost(to)),
                "input", KillEffectShardKind.RANDOM.displayName(),
                "output", to.displayName());
        if (KillEffectShards.combine(player, to)) {
            playConfirm();
            player.sendMessage(GameConfigManager.getMessage("shards.kill-effect-combined", vars));
        } else {
            playError();
            player.sendMessage(GameConfigManager.getMessage("shards.kill-effect-combine-insufficient", vars));
        }
        populate();
        update();
    }

    private static String describe(Rarity rarity, String kindDisplay) {
        return SkinShards.formatRarity(rarity) + " " + kindDisplay;
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
