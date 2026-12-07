package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.KillEffectShardKind;
import me.stolyy.heroes.progression.KillEffectShards;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ShardKind;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundBuilder;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shard hub: row 1 forges Broken Shards and redeems {@link ShardKind#RANDOM} shards directly, row 2 opens hero pickers
 * for {@link ShardKind#HERO_SELECT}, row 3 opens skin pickers for {@link ShardKind#SKIN_SELECT},
 * and the bottom bar opens {@link ShardCombineGUI}. The right-hand column does the same for the three
 * {@link KillEffectShardKind Kill Effect Shards}.
 */
public class ShardsGUI extends GUI {
    private static final int SLOT_BROKEN = 2;
    private static final int SLOT_RANDOM_RARE = 4;
    private static final int SLOT_RANDOM_LEGENDARY = 6;
    private static final int SLOT_KILL_EFFECT = 8;

    private static final int SLOT_HERO_RARE = 13;
    private static final int SLOT_HERO_LEGENDARY = 15;
    private static final int SLOT_KILL_EFFECT_HERO = 17;

    private static final int SLOT_SKIN_RARE = 22;
    private static final int SLOT_SKIN_LEGENDARY = 24;
    private static final int SLOT_KILL_EFFECT_CHOSEN = 26;

    private static final int SLOT_COMBINE = 31;
    private static final int SLOT_BACK = 35;

    private final @Nullable GUI returnTo;

    public ShardsGUI(Player player, @Nullable GUI returnTo) {
        super(player, 36, GuiText.raw("gui.shards.title"));
        this.returnTo = returnTo;
    }

    /** Shared post-redemption announcement and sound used by all three shard kinds. */
    /** Closes the menu and plays Crack the Shard; the chat line lands when the card is revealed (or it's skipped). */
    static void announceWon(Player player, SkinShards.PoolEntry won, Rarity rarity) {
        GUIManager.close(player);
        me.stolyy.heroes.vfx.killeffect.ShardPullAnimation.play(player, won.heroId(), won.skin(), rarity,
                () -> player.sendMessage(GameConfigManager.getMessage("shards.consumed", Map.of(
                        "skin", won.skin().getDisplayName(),
                        "hero", HeroConfig.formatName(won.heroId()),
                        "rarity", SkinShards.formatRarity(rarity)))));
    }

    /**
     * Reports opening a Kill Effect Shard from {@code gui}: a win closes the menu, says so and plays the effect in front
     * of the player; a refusal says why (the shard was kept). Returns true on a win.
     */
    static boolean reportKillEffect(GUI gui, KillEffectShardKind kind, KillEffectShards.ConsumeResult result) {
        if (result.failure() != SkinShards.Failure.NONE) {
            refuseKillEffect(gui, kind, result.failure());
            return false;
        }
        Player player = gui.player;
        KillEffects.KillEffect won = result.won();
        GUIManager.close(player);
        player.sendMessage(GameConfigManager.getMessage("shards.kill-effect-won", Map.of("effect", won.displayName())));
        String hero = KillEffects.playReveal(player, won);
        player.sendActionBar(GameConfigManager.getMessage("kill-effects.preview.playing",
                Map.of("effect", won.displayName(), "hero", hero)));
        return true;
    }

    /** Error sound and why a {@code kind} Kill Effect Shard cannot be opened right now. */
    static void refuseKillEffect(GUI gui, KillEffectShardKind kind, SkinShards.Failure failure) {
        String key = switch (failure) {
            case NO_SHARDS -> "shards.kill-effect-none";
            case EMPTY_POOL -> "shards.kill-effect-empty-pool";
            case NONE -> throw new IllegalArgumentException("Not a refusal: " + failure);
        };
        gui.playError();
        gui.player.sendMessage(GameConfigManager.getMessage(key, Map.of("kind", kind.displayName())));
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);

        int rarePool = SkinShards.eligiblePool(player, Rarity.RARE).size();
        int legendaryPool = SkinShards.eligiblePool(player, Rarity.LEGENDARY).size();

        inventoryItems.put(SLOT_BROKEN, brokenItem(stats));
        inventoryItems.put(SLOT_RANDOM_RARE, shardItem(stats, ShardKind.RANDOM, Rarity.RARE, Material.PRISMARINE_SHARD, rarePool));
        inventoryItems.put(SLOT_RANDOM_LEGENDARY, shardItem(stats, ShardKind.RANDOM, Rarity.LEGENDARY, Material.AMETHYST_SHARD, legendaryPool));

        inventoryItems.put(SLOT_HERO_RARE, shardItem(stats, ShardKind.HERO_SELECT, Rarity.RARE, Material.DIAMOND, rarePool));
        inventoryItems.put(SLOT_HERO_LEGENDARY, shardItem(stats, ShardKind.HERO_SELECT, Rarity.LEGENDARY, Material.NETHER_STAR, legendaryPool));

        inventoryItems.put(SLOT_SKIN_RARE, shardItem(stats, ShardKind.SKIN_SELECT, Rarity.RARE, Material.ENCHANTED_BOOK, rarePool));
        inventoryItems.put(SLOT_SKIN_LEGENDARY, shardItem(stats, ShardKind.SKIN_SELECT, Rarity.LEGENDARY, Material.TOTEM_OF_UNDYING, legendaryPool));

        int killEffectPool = KillEffectShards.eligible(player).size();
        int heroKillEffectPool = KillEffectShards.eligibleByHero(player).values().stream().mapToInt(List::size).sum();
        inventoryItems.put(SLOT_KILL_EFFECT, killEffectItem(stats, KillEffectShardKind.RANDOM, Material.FIRE_CHARGE, killEffectPool));
        inventoryItems.put(SLOT_KILL_EFFECT_HERO, killEffectItem(stats, KillEffectShardKind.HERO, Material.BLAZE_POWDER, heroKillEffectPool));
        inventoryItems.put(SLOT_KILL_EFFECT_CHOSEN, killEffectItem(stats, KillEffectShardKind.CHOSEN, Material.DRAGON_BREATH, killEffectPool));

        inventoryItems.put(SLOT_COMBINE, ItemBuilder.from(Material.ANVIL)
                .name(GuiText.component("gui.shards.combine-button-name"))
                .lore(GuiText.lore("gui.shards.combine-button-lore"))
                .build());

        inventoryItems.put(SLOT_BACK, backItem());
    }

    private ItemStack shardItem(PlayerStats stats, ShardKind kind, Rarity rarity, Material material, int poolSize) {
        String rarityKey = rarity.name().toLowerCase(Locale.ROOT);
        int count = stats.getShardCount(kind, rarity);

        String nameKey = switch (kind) {
            case RANDOM -> "gui.shards.rarity-" + rarityKey + "-name";
            case HERO_SELECT -> "gui.shards.hero-select-" + rarityKey + "-name";
            case SKIN_SELECT -> "gui.shards.skin-select-" + rarityKey + "-name";
        };
        String actionKey = switch (kind) {
            case RANDOM -> "gui.shards.consume-lore";
            case HERO_SELECT -> "gui.shards.open-hero-select-lore";
            case SKIN_SELECT -> "gui.shards.open-skin-select-lore";
        };

        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.owned-lore", "count", count));
        lore.add(GuiText.component("gui.shards.pool-lore", "pool", poolSize));
        lore.add(Component.empty());
        if (count <= 0) {
            lore.add(GuiText.component("gui.shards.none-lore"));
        } else if (poolSize <= 0) {
            lore.add(GuiText.component("gui.shards.empty-pool-lore"));
        } else {
            lore.add(GuiText.component(actionKey));
        }

        ItemStack item = ItemBuilder.from(material)
                .amount(Math.max(1, Math.min(64, count)))
                .name(GuiText.component(nameKey))
                .lore(lore)
                .build();
        // shown as the 3D Smash crystal from Crack the Shard, in the rarity's colour (Hero4Pack shards_crystal_<rarity>)
        item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "shards_crystal_" + rarityKey));
        return item;
    }

    /** A Kill Effect Shard: how many they own, how many effects it could still give, and what a click does. */
    private ItemStack killEffectItem(PlayerStats stats, KillEffectShardKind kind, Material material, int poolSize) {
        int count = stats.getKillEffectShards(kind);
        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.owned-lore", "count", count));
        lore.add(GuiText.component("gui.shards.kill-effect-pool-lore", "pool", poolSize));
        lore.add(Component.empty());
        if (count <= 0) {
            lore.add(GuiText.component("gui.shards.kill-effect-none-lore"));
        } else if (poolSize <= 0) {
            lore.add(GuiText.component("gui.shards.kill-effect-empty-pool-lore"));
        } else {
            lore.add(GuiText.component("gui.shards.kill-effect-open-" + kind.key() + "-lore"));
        }
        return ItemBuilder.from(material)
                .amount(Math.max(1, Math.min(64, count)))
                .name(GuiText.component("gui.shards.kill-effect-name", "kind", kind.displayName()))
                .lore(lore)
                .build();
    }

    /**
     * Shards are opened, combined and forged only by a player who is free in the lobby. Returns true, after
     * closing the menu and telling them, when {@code player} is in a game or in practice.
     */
    public static boolean refuseOutsideLobby(Player player) {
        if (!GameManager.isPlayerInGame(player) && !PracticeManager.isPracticing(player)) return false;
        player.closeInventory();
        player.sendMessage(GameConfigManager.getMessage("shards.lobby-only"));
        return true;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (ShardsGUI.refuseOutsideLobby(player)) return;
        switch (event.getSlot()) {
            case SLOT_BROKEN -> forgeBroken();
            case SLOT_RANDOM_RARE -> consumeRandom(Rarity.RARE);
            case SLOT_RANDOM_LEGENDARY -> consumeRandom(Rarity.LEGENDARY);

            case SLOT_HERO_RARE -> openSelection(ShardKind.HERO_SELECT, Rarity.RARE);
            case SLOT_HERO_LEGENDARY -> openSelection(ShardKind.HERO_SELECT, Rarity.LEGENDARY);

            case SLOT_SKIN_RARE -> openSelection(ShardKind.SKIN_SELECT, Rarity.RARE);
            case SLOT_SKIN_LEGENDARY -> openSelection(ShardKind.SKIN_SELECT, Rarity.LEGENDARY);

            case SLOT_KILL_EFFECT -> reportKillEffect(this, KillEffectShardKind.RANDOM, KillEffectShards.consumeRandom(player));
            case SLOT_KILL_EFFECT_HERO -> openKillEffectSelection(KillEffectShardKind.HERO);
            case SLOT_KILL_EFFECT_CHOSEN -> openKillEffectSelection(KillEffectShardKind.CHOSEN);

            case SLOT_COMBINE -> GUIManager.open(player, new ShardCombineGUI(player, this));
            case SLOT_BACK -> {
                if (returnTo != null) GUIManager.open(player, returnTo);
                else GUIManager.close(player);
            }
        }
    }

    /** Broken Shards: one per finished game; click to forge 10 into a Rare Skin Shard (the white crystal). */
    private ItemStack brokenItem(PlayerStats stats) {
        int count = stats.getBrokenShards();
        int need = SkinShards.BROKEN_PER_RARE;
        List<Component> lore = new ArrayList<>();
        lore.add(GuiText.component("gui.shards.owned-lore", "count", count));
        lore.addAll(GuiText.lore("gui.shards.broken-lore", "need", need));
        lore.add(GuiText.component("gui.shards.broken-kill-effect-lore", "need", KillEffectShards.BROKEN_COST));
        lore.add(Component.empty());
        lore.add(GuiText.component(count >= need ? "gui.shards.broken-forge-lore" : "gui.shards.broken-progress-lore",
                "have", count % need, "need", need));
        ItemStack item = ItemBuilder.from(Material.ECHO_SHARD)
                .amount(Math.max(1, Math.min(64, count)))
                .name(GuiText.component("gui.shards.broken-name"))
                .lore(lore)
                .build();
        item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "shards_crystal_normal"));
        return item;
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
            case NONE -> {
                announceWon(player, result.won(), rarity);
            }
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

    /** Opens the hero picker (Hero Kill Effect Shard) or the effect picker (Chosen Kill Effect Shard). */
    private void openKillEffectSelection(KillEffectShardKind kind) {
        if (PlayerStatsManager.getStats(player).getKillEffectShards(kind) <= 0) {
            refuseKillEffect(this, kind, SkinShards.Failure.NO_SHARDS);
            return;
        }
        boolean empty = kind == KillEffectShardKind.HERO
                ? KillEffectShards.eligibleByHero(player).isEmpty()
                : KillEffectShards.eligible(player).isEmpty();
        if (empty) {
            refuseKillEffect(this, kind, SkinShards.Failure.EMPTY_POOL);
            return;
        }
        GUI picker = kind == KillEffectShardKind.HERO
                ? new ShardKillEffectHeroGUI(player, this)
                : new ShardKillEffectSelectGUI(player, this);
        GUIManager.open(player, picker);
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
