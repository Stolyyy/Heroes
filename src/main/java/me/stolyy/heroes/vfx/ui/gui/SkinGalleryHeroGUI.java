package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The skin gallery's hero list: one icon per hero that has gallery skins. Picking a hero opens
 * {@link SkinGalleryGUI} narrowed to it; the "all heroes" button opens the full gallery.
 */
public class SkinGalleryHeroGUI extends GUI {
    private static final int PAGE_CAP = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_ALL = 49;
    private static final int SLOT_NEXT = 53;

    /** What the gallery itself returns to; handed on unchanged to the gallery this opens. */
    private final @Nullable GUI galleryReturnTo;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, String> slotToHero = new HashMap<>();
    private List<String> heroes;

    public SkinGalleryHeroGUI(Player player, @Nullable GUI galleryReturnTo) {
        super(player, 54, GuiText.raw("gui.skin-gallery.hero-title"));
        this.galleryReturnTo = galleryReturnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToHero.clear();
        if (heroes == null) heroes = SkinGalleryGUI.galleryHeroes();

        List<String> slice = pager.slice(heroes);
        for (int i = 0; i < slice.size(); i++) {
            String heroId = slice.get(i);
            inventoryItems.put(i, ItemBuilder.from(Material.SPONGE)
                    .name(GuiText.component("gui.skin-gallery.hero-item-name", "hero", HeroConfig.formatName(heroId)))
                    .lore(List.of(
                            GuiText.component("gui.skin-gallery.hero-count-lore", "count", SkinGalleryGUI.skinsOf(heroId).size()),
                            Component.empty(),
                            GuiText.component("gui.skin-gallery.hero-click-lore")))
                    .modelData("gui", "heroes", heroId.toLowerCase(Locale.ROOT))
                    .build());
            slotToHero.put(i, heroId);
        }

        if (pager.hasPrev()) {
            inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.prev-page")).build());
        }
        inventoryItems.put(SLOT_ALL, ItemBuilder.from(Material.BOOK)
                .name(GuiText.component("gui.skin-gallery.hero-all-name"))
                .build());
        if (pager.hasNext(heroes.size())) {
            inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW).name(GuiText.component("gui.nav.next-page")).build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_ALL) {
            playClick();
            GUIManager.open(player, new SkinGalleryGUI(player, galleryReturnTo));
            return;
        }
        if (slot == SLOT_PREV && pager.prev()) {
            playClick();
            populate();
            update();
            return;
        }
        if (slot == SLOT_NEXT && pager.next(heroes.size())) {
            playClick();
            populate();
            update();
            return;
        }
        String heroId = slotToHero.get(slot);
        if (heroId == null) return;
        playClick();
        GUIManager.open(player, new SkinGalleryGUI(player, galleryReturnTo, heroId));
    }

    @Override
    protected GUI getParentGUI() {
        return galleryReturnTo;
    }
}
