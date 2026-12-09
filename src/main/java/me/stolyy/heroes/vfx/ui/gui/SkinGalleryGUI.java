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
import net.kyori.adventure.text.Component;
import me.stolyy.heroes.vfx.ui.GuiText;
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
import java.util.Map;

/**
 * {@code /skingallery}: every rarity skin of every hero (no default / masterskin), owned or not (heads as icons, hero then rarity order). Right-click
 * one to preview it in front of you - its card spins in and the skin rises beside it, as a Legendary shard pull does
 * ({@link ShardPullAnimation#preview}). Crouch to dismiss a preview early.
 *
 * <p>The gallery can be narrowed to one hero: {@code /skingallery <hero>}, or the filter button, which opens
 * {@link SkinGalleryHeroGUI}. A filtered gallery is its own menu, since the hero is in the title.
 */
public class SkinGalleryGUI extends GUI {
    private static final int PAGE_CAP = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_FILTER = 47;
    private static final int SLOT_CLOSE = 49;
    private static final int SLOT_NEXT = 53;

    private final @Nullable GUI returnTo;
    /** Hero id the gallery is narrowed to, or null for every hero. */
    private final @Nullable String heroFilter;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, SkinShards.PoolEntry> slotToEntry = new HashMap<>();
    private List<SkinShards.PoolEntry> all;

    public SkinGalleryGUI(Player player, @Nullable GUI returnTo) {
        this(player, returnTo, null);
    }

    public SkinGalleryGUI(Player player, @Nullable GUI returnTo, @Nullable String heroFilter) {
        super(player, 54, heroFilter == null
                ? GuiText.raw("gui.skin-gallery.title")
                : GuiText.raw("gui.skin-gallery.title-hero", "hero", HeroConfig.formatName(heroFilter)));
        this.returnTo = returnTo;
        this.heroFilter = heroFilter;
    }

    /** Every skin, heroes A-Z, each hero's skins normal -> rare -> legendary (unrated ones first). */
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

    /** One hero's gallery skins, normal -> rare -> legendary. Default and masterskin are not gallery skins. */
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

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToEntry.clear();
        if (all == null) all = heroFilter == null ? everySkin() : skinsOf(heroFilter);
        PlayerStats stats = PlayerStatsManager.getStats(player);

        List<SkinShards.PoolEntry> slice = pager.slice(all);
        for (int i = 0; i < slice.size(); i++) {
            SkinShards.PoolEntry e = slice.get(i);
            HeroSkin skin = e.skin();
            Rarity rarity = skin.getRarity();
            List<Component> lore = new ArrayList<>();
            lore.add(line(HeroConfig.formatName(e.heroId()), NamedTextColor.GRAY));
            if (rarity != null) {
                lore.add(line(SkinShards.formatRarity(rarity), TextColor.color(switch (rarity) {
                    case RARE -> 0x2EC6E2;
                    case LEGENDARY -> 0xF7A009;
                })).decoration(TextDecoration.BOLD, true));
            }
            boolean owned = skin.getId().equalsIgnoreCase("default") || stats.ownsSkin(e.heroId(), skin.getId());
            lore.add(GuiText.component(owned ? "gui.skin-gallery.owned-lore" : "gui.skin-gallery.not-owned-lore"));
            lore.add(Component.empty());
            lore.add(GuiText.component("gui.skin-gallery.preview-lore"));
            ItemStack icon = ItemBuilder.from(Material.SPONGE)
                    .name(line(plain(skin.getDisplayName()), NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true))
                    .lore(lore)
                    .modelData(HeroConfig.assetKey(e.heroId()), "head", skin.getId())
                    .build();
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
        inventoryItems.put(SLOT_FILTER, ItemBuilder.from(Material.HOPPER)
                .name(GuiText.component("gui.skin-gallery.filter-name"))
                .lore(filterLore)
                .build());
        inventoryItems.put(SLOT_CLOSE, returnTo != null ? backItem()
                : ItemBuilder.from(Material.BARRIER).name(GuiText.component("gui.nav.close")).build());
        if (pager.hasNext(all.size())) {
            inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.next-page")).build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_CLOSE) {
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }
        if (slot == SLOT_FILTER) {
            playClick();
            // Right-click drops the filter; any other click opens the hero list.
            GUIManager.open(player, heroFilter != null && event.isRightClick()
                    ? new SkinGalleryGUI(player, returnTo)
                    : new SkinGalleryHeroGUI(player, returnTo));
            return;
        }
        if (slot == SLOT_PREV && pager.prev()) {
            playClick();
            populate();
            update();
            return;
        }
        if (slot == SLOT_NEXT && pager.next(all.size())) {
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

    private static List<String> wrap(String s, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split("\\s+")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > width) { out.add(cur.toString()); cur.setLength(0); }
            if (cur.length() > 0) cur.append(' ');
            cur.append(word);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private static String plain(String s) {
        return s.replaceAll("<[^>]*>", "").replaceAll("[&\u00a7][0-9a-fk-orA-FK-OR]", "");
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}