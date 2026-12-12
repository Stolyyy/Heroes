package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.killeffect.ShardPullAnimation;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only paginated viewer of every unowned eligible skin in {@link SkinShards#eligiblePool} for
 * a given rarity. Right-click any skin to preview it in the lobby.
 */
public class ShardPoolGUI extends GUI {
    private static final int PAGE_CAP = 45;
    private static final int SLOT_EMPTY = 22;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_BACK = 49;
    private static final int SLOT_NEXT = 53;

    private final Rarity rarity;
    private final @Nullable GUI returnTo;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, SkinShards.PoolEntry> slotToEntry = new HashMap<>();
    private int totalSkins;

    public ShardPoolGUI(Player player, Rarity rarity, @Nullable GUI returnTo) {
        super(player, 54, GuiText.raw("gui.shards.pool-title",
                "rarity", SkinShards.formatRarity(rarity)));
        this.rarity = rarity;
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToEntry.clear();

        List<SkinShards.PoolEntry> pool = SkinShards.eligiblePool(player, rarity);
        totalSkins = pool.size();
        String rarityKey = rarity.name().toLowerCase(Locale.ROOT);

        if (pool.isEmpty()) {
            inventoryItems.put(SLOT_EMPTY, ItemBuilder.from(Material.BARRIER)
                    .name(GuiText.component("gui.shards.empty-pool-lore"))
                    .build());
        } else {
            List<SkinShards.PoolEntry> slice = pager.slice(pool);
            for (int i = 0; i < slice.size(); i++) {
                SkinShards.PoolEntry entry = slice.get(i);
                String heroId = entry.heroId();
                List<Component> lore = List.of(
                        GuiText.component("gui.shards.skin-select-hero-lore", "hero", HeroConfig.formatName(heroId)),
                        GuiText.component("gui.skins.rarity." + rarityKey),
                        Component.empty(),
                        GuiText.component("gui.skin-gallery.preview-lore"));
                ItemStack icon = ItemBuilder.from(Material.SPONGE)
                        .name(GuiText.component("gui.shards.skin-select-item-name", "skin", entry.skin().getDisplayName()))
                        .lore(lore)
                        .modelData(HeroConfig.assetKey(heroId), "head", entry.skin().getId())
                        .build();
                inventoryItems.put(i, icon);
                slotToEntry.put(i, entry);
            }
        }

        if (pager.hasPrev()) {
            inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.prev-page"))
                    .build());
        }
        inventoryItems.put(SLOT_BACK, backItem());
        if (pager.hasNext(totalSkins)) {
            inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.next-page"))
                    .build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == SLOT_BACK) {
            playClick();
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }
        if (slot == SLOT_PREV && pager.prev()) {
            playClick();
            populate();
            update();
            return;
        }
        if (slot == SLOT_NEXT && pager.next(totalSkins)) {
            playClick();
            populate();
            update();
            return;
        }
        SkinShards.PoolEntry entry = slotToEntry.get(slot);
        if (entry == null || !event.isRightClick()) return;
        GUIManager.close(player);
        ShardPullAnimation.preview(player, entry.heroId(), entry.skin(), rarity);
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
