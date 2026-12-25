package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.killeffect.ShardPullAnimation;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /skingallery} and Shards "Owned Skins" browser: every rarity skin of every hero (no
 * default / masterskin). Owned skins show their hero head model; unowned skins show as gray dye.
 * Supports sorting (Owned First / By Hero / By Rarity), hero filtering, rarity filtering, and
 * right-clicking any skin (owned or unowned) to preview it via {@link ShardPullAnimation#preview}.
 */
public class SkinGalleryGUI extends GUI {
    public enum SortMode {
        OWNED_FIRST,
        HERO,
        RARITY;

        SortMode next() {
            SortMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        String labelKey() {
            return switch (this) {
                case OWNED_FIRST -> "gui.skin-gallery.sort-owned";
                case HERO -> "gui.skin-gallery.sort-hero";
                case RARITY -> "gui.skin-gallery.sort-rarity";
            };
        }
    }

    private static final int PAGE_CAP = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_FILTER_HERO = 47;
    private static final int SLOT_SORT = 48;
    private static final int SLOT_CLOSE = 49;
    private static final int SLOT_FILTER_RARITY = 51;
    private static final int SLOT_NEXT = 53;

    private final @Nullable GUI returnTo;
    /** Hero id the gallery is narrowed to, or null for every hero. */
    private final @Nullable String heroFilter;
    private @Nullable Rarity rarityFilter;
    private SortMode sortMode;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, SkinShards.PoolEntry> slotToEntry = new HashMap<>();
    private List<SkinShards.PoolEntry> displayed = List.of();

    public SkinGalleryGUI(Player player, @Nullable GUI returnTo) {
        this(player, returnTo, null, null, SortMode.OWNED_FIRST);
    }

    public SkinGalleryGUI(Player player, @Nullable GUI returnTo, @Nullable String heroFilter) {
        this(player, returnTo, heroFilter, null, SortMode.OWNED_FIRST);
    }

    public SkinGalleryGUI(Player player, @Nullable GUI returnTo, @Nullable String heroFilter,
                          @Nullable Rarity rarityFilter, SortMode sortMode) {
        super(player, 54, heroFilter == null
                ? GuiText.raw("gui.skin-gallery.title")
                : GuiText.raw("gui.skin-gallery.title-hero", "hero", HeroConfig.formatName(heroFilter)));
        this.returnTo = returnTo;
        this.heroFilter = heroFilter;
        this.rarityFilter = rarityFilter;
        this.sortMode = sortMode;
    }

    /** Every skin, heroes A-Z, each hero's skins rare -> legendary. */
    public static List<SkinShards.PoolEntry> everySkin() {
        List<SkinShards.PoolEntry> out = new ArrayList<>();
        for (String heroId : galleryHeroes()) {
            out.addAll(skinsOf(heroId));
        }
        return out;
    }

    /** Heroes with at least one gallery skin, A-Z by display name. */
    public static List<String> galleryHeroes() {
        List<String> heroIds = new ArrayList<>(HeroConfig.getAvailableNames());
        heroIds.removeIf(heroId -> HeroConfig.isAdminOnly(heroId) || skinsOf(heroId).isEmpty());
        heroIds.sort(Comparator.comparing(HeroConfig::formatName));
        return heroIds;
    }

    /** One hero's gallery skins, rare -> legendary. Default and masterskin are not gallery skins. */
    public static List<SkinShards.PoolEntry> skinsOf(String heroId) {
        List<HeroSkin> skins = new ArrayList<>(CosmeticManager.selectableSkins(heroId));
        skins.removeIf(skin -> skin.getRarity() == null);
        skins.sort(Comparator.comparingInt(s -> s.getRarity().ordinal()));
        List<SkinShards.PoolEntry> out = new ArrayList<>();
        for (HeroSkin skin : skins) {
            out.add(new SkinShards.PoolEntry(heroId, skin));
        }
        return out;
    }

    private static Component line(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static boolean isOwned(PlayerStats stats, SkinShards.PoolEntry e) {
        return e.skin().getId().equalsIgnoreCase("default") || stats.ownsSkin(e.heroId(), e.skin().getId());
    }

    private List<SkinShards.PoolEntry> buildList(PlayerStats stats) {
        List<SkinShards.PoolEntry> list = new ArrayList<>(heroFilter == null ? everySkin() : skinsOf(heroFilter));
        if (rarityFilter != null) {
            list.removeIf(e -> e.skin().getRarity() != rarityFilter);
        }
        Comparator<SkinShards.PoolEntry> byHero = Comparator
                .comparing((SkinShards.PoolEntry e) -> HeroConfig.formatName(e.heroId()))
                .thenComparingInt(e -> e.skin().getRarity() != null ? e.skin().getRarity().ordinal() : -1)
                .thenComparing(e -> plain(e.skin().getDisplayName()));
        Comparator<SkinShards.PoolEntry> byRarity = Comparator
                .comparingInt((SkinShards.PoolEntry e) -> e.skin().getRarity() != null ? -e.skin().getRarity().ordinal() : 1)
                .thenComparing(e -> HeroConfig.formatName(e.heroId()))
                .thenComparing(e -> plain(e.skin().getDisplayName()));
        switch (sortMode) {
            case OWNED_FIRST -> list.sort(Comparator
                    .comparing((SkinShards.PoolEntry e) -> !isOwned(stats, e))
                    .thenComparing(byHero));
            case HERO -> list.sort(byHero);
            case RARITY -> list.sort(byRarity);
        }
        return list;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToEntry.clear();
        PlayerStats stats = PlayerStatsManager.getStats(player);
        displayed = buildList(stats);

        List<SkinShards.PoolEntry> slice = pager.slice(displayed);
        for (int i = 0; i < slice.size(); i++) {
            SkinShards.PoolEntry e = slice.get(i);
            HeroSkin skin = e.skin();
            Rarity rarity = skin.getRarity();
            boolean owned = isOwned(stats, e);

            List<Component> lore = new ArrayList<>();
            lore.add(line(HeroConfig.formatName(e.heroId()), NamedTextColor.GRAY));
            if (rarity != null) {
                lore.add(line(SkinShards.formatRarity(rarity), TextColor.color(switch (rarity) {
                    case RARE -> 0x2EC6E2;
                    case LEGENDARY -> 0xF7A009;
                })).decoration(TextDecoration.BOLD, true));
            }
            lore.add(GuiText.component(owned ? "gui.skin-gallery.owned-lore" : "gui.skin-gallery.not-owned-lore"));
            lore.add(Component.empty());
            lore.add(GuiText.component("gui.skin-gallery.preview-lore"));

            ItemStack icon;
            if (owned) {
                icon = ItemBuilder.from(Material.SPONGE)
                        .name(line(plain(skin.getDisplayName()), NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true))
                        .lore(lore)
                        .modelData(HeroConfig.assetKey(e.heroId()), "head", skin.getId())
                        .build();
            } else {
                icon = ItemBuilder.from(Material.GRAY_DYE)
                        .name(line(plain(skin.getDisplayName()), NamedTextColor.GRAY))
                        .lore(lore)
                        .build();
            }
            inventoryItems.put(i, icon);
            slotToEntry.put(i, e);
        }

        if (pager.hasPrev()) {
            inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.prev-page")).build());
        }

        List<Component> filterLore = new ArrayList<>();
        filterLore.add(heroFilter == null
                ? GuiText.component("gui.skin-gallery.filter-all-lore")
                : GuiText.component("gui.skin-gallery.filter-hero-lore", "hero", HeroConfig.formatName(heroFilter)));
        filterLore.add(Component.empty());
        filterLore.add(GuiText.component("gui.skin-gallery.filter-click-lore"));
        if (heroFilter != null) filterLore.add(GuiText.component("gui.skin-gallery.filter-clear-lore"));
        inventoryItems.put(SLOT_FILTER_HERO, ItemBuilder.from(Material.HOPPER)
                .name(GuiText.component("gui.skin-gallery.filter-name"))
                .lore(filterLore)
                .build());

        List<Component> sortLore = List.of(
                GuiText.component("gui.skin-gallery.sort-current-lore", "mode", GuiText.raw(sortMode.labelKey())),
                Component.empty(),
                GuiText.component("gui.skin-gallery.sort-click-lore"));
        inventoryItems.put(SLOT_SORT, ItemBuilder.from(Material.COMPASS)
                .name(GuiText.component("gui.skin-gallery.sort-name"))
                .lore(sortLore)
                .build());

        inventoryItems.put(SLOT_CLOSE, returnTo != null ? backItem()
                : ItemBuilder.from(Material.BARRIER).name(GuiText.component("gui.nav.close")).build());

        Material rarityMat = rarityFilter == null ? Material.NETHER_STAR
                : (rarityFilter == Rarity.RARE ? Material.PRISMARINE_SHARD : Material.AMETHYST_SHARD);
        String rarityLabel = rarityFilter == null
                ? GuiText.raw("gui.skin-gallery.rarity-all")
                : SkinShards.formatRarity(rarityFilter);
        List<Component> rarityLore = List.of(
                GuiText.component("gui.skin-gallery.rarity-current-lore", "rarity", rarityLabel),
                Component.empty(),
                GuiText.component("gui.skin-gallery.rarity-click-lore"));
        inventoryItems.put(SLOT_FILTER_RARITY, ItemBuilder.from(rarityMat)
                .name(GuiText.component("gui.skin-gallery.rarity-name"))
                .lore(rarityLore)
                .build());

        if (pager.hasNext(displayed.size())) {
            inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.next-page")).build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_CLOSE) {
            playClick();
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }
        if (slot == SLOT_FILTER_HERO) {
            playClick();
            GUIManager.open(player, heroFilter != null && event.isRightClick()
                    ? new SkinGalleryGUI(player, returnTo, null, rarityFilter, sortMode)
                    : new SkinGalleryHeroGUI(player, returnTo, rarityFilter, sortMode));
            return;
        }
        if (slot == SLOT_SORT) {
            playClick();
            sortMode = sortMode.next();
            pager.reset();
            populate();
            update();
            return;
        }
        if (slot == SLOT_FILTER_RARITY) {
            playClick();
            rarityFilter = nextRarity(rarityFilter);
            pager.reset();
            populate();
            update();
            return;
        }
        if (slot == SLOT_PREV && pager.prev()) {
            playClick();
            populate();
            update();
            return;
        }
        if (slot == SLOT_NEXT && pager.next(displayed.size())) {
            playClick();
            populate();
            update();
            return;
        }
        SkinShards.PoolEntry e = slotToEntry.get(slot);
        if (e == null || !event.isRightClick()) return;
        GUIManager.close(player);
        Rarity rarity = e.skin().getRarity() != null ? e.skin().getRarity() : Rarity.RARE;
        ShardPullAnimation.preview(player, e.heroId(), e.skin(), rarity);
    }

    private static @Nullable Rarity nextRarity(@Nullable Rarity current) {
        if (current == null) return Rarity.RARE;
        return current == Rarity.RARE ? Rarity.LEGENDARY : null;
    }

    private static String plain(String s) {
        return s.replaceAll("<[^>]*>", "").replaceAll("[&\u00a7][0-9a-fk-orA-FK-OR]", "");
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
