package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.command.general.SkinCommand;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ProgressionConfig;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import me.stolyy.heroes.vfx.ui.visual.HeroNpcSkins;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Skin picker populated from non-hidden entries under the hero's {@code skins:} YML section. The inventory grows a row
 * per 9 skins (up to {@link #PAGE_CAP}) above a navigation row; past that it pages, like the shard skin picker.
 */
public class SkinSelectGUI extends GUI {
    private static final int PAGE_CAP = 45;

    private final String heroName;
    private final int navRow;
    private final int slotPrev;
    private final int slotBack;
    private final int slotNext;
    private final Pager pager = new Pager(PAGE_CAP);
    private int totalSkins;
    private final @Nullable GUI returnTo;
    private final Map<Integer, HeroSkin> slotToSkin = new HashMap<>();
    private final Set<Integer> lockedSlots = new HashSet<>();

    public SkinSelectGUI(Player player, String heroName, @Nullable GUI returnTo) {
        super(player, sizeFor(heroName), GuiText.raw("gui.skins.title", "hero", HeroConfig.formatName(heroName)));
        this.heroName = heroName;
        this.navRow = size - 9;
        this.slotPrev = navRow;
        this.slotBack = navRow + 4;
        this.slotNext = navRow + 8;
        this.returnTo = returnTo;
    }

    /** Skin rows (one per 9 skins, 1..5) plus the navigation row. */
    private static int sizeFor(String heroName) {
        int skins = CosmeticManager.selectableSkins(heroName).size();
        int rows = Math.max(1, Math.min(PAGE_CAP / 9, (skins + 8) / 9));
        return (rows + 1) * 9;
    }

    /**
     * Clears any admin test skin and lobby preview for {@code heroName}, persists the owned selection, refreshes NPCs,
     * and plays feedback.
     */
    public static void applySelection(Player player, String heroName, HeroSkin skin) {
        CosmeticManager.clearPreview(player.getUniqueId(), heroName);
        PlayerStatsManager.getStats(player).setSkinForHero(heroName, skin.getId());
        HeroNpcSkins.endPreview(player, heroName);
        HeroNpcSkins.refresh(player, heroName);
        player.sendMessage(GuiText.component("gui.skins.changed",
                "hero", HeroConfig.formatName(heroName),
                "skin", skin.getDisplayName()));
        sendNextGameNotice(player);
        SoundBuilder.of(Sound.ENTITY_PLAYER_LEVELUP).pitch(1.2f).play(player);
    }

    /**
     * Shows {@code skin} on the hero's lobby NPC to {@code player} only, for a few seconds. Any player, any skin;
     * it never reaches games. Closes the menu so the NPC can be seen.
     */
    public static void applyLobbyPreview(Player player, String heroName, HeroSkin skin) {
        String hero = HeroConfig.formatName(heroName);
        if (!HeroNpcSkins.showPreview(player, heroName, skin)) {
            SoundBuilder.of(Sound.ENTITY_VILLAGER_NO).play(player);
            player.sendMessage(GuiText.component("gui.skins.lobby-preview-no-npc", "hero", hero));
            return;
        }
        GUIManager.close(player);
        int ticks = HeroNpcSkins.previewTicks();
        String seconds = ticks % 20 == 0 ? String.valueOf(ticks / 20) : String.format(Locale.ROOT, "%.1f", ticks / 20.0);
        player.sendMessage(GuiText.component("gui.skins.lobby-previewed", Map.of(
                "hero", hero,
                "skin", skin.getDisplayName(),
                "seconds", seconds)));
        SoundBuilder.of(Sound.UI_BUTTON_CLICK).play(player);
    }

    /**
     * Admin test tool behind {@link SkinCommand#PREVIEW_PERMISSION}: wears an unowned skin until logout, in games
     * too, without touching ownership or the saved selection.
     */
    public static void applyAdminPreview(Player player, String heroName, HeroSkin skin) {
        CosmeticManager.setPreview(player.getUniqueId(), heroName, skin.getId());
        HeroNpcSkins.refresh(player, heroName);
        player.sendMessage(GuiText.component("gui.skins.previewed",
                "hero", HeroConfig.formatName(heroName),
                "skin", skin.getDisplayName()));
        sendNextGameNotice(player);
        SoundBuilder.of(Sound.ENTITY_PLAYER_LEVELUP).pitch(1.4f).play(player);
    }

    /**
     * The live hero's skin is fixed when the hero is built (CosmeticManager.apply), so a pick made
     * while attached to a game only shows from the next one. Say so, as hero selection does.
     */
    private static void sendNextGameNotice(Player player) {
        if (GameManager.isPlayerInGame(player)) {
            player.sendMessage(GuiText.component("gui.skins.next-game"));
        }
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToSkin.clear();
        lockedSlots.clear();

        PlayerStats stats = PlayerStatsManager.getStats(player);
        HeroSkin resolved = CosmeticManager.resolveOwnedSkin(stats, heroName);
        String selected = resolved != null ? resolved.getId() : "default";
        String previewed = CosmeticManager.getPreview(player.getUniqueId(), heroName);
        boolean canPreview = player.hasPermission(SkinCommand.PREVIEW_PERMISSION);
        int masterLevel = ProgressionConfig.getMasterSkinLevel();

        List<HeroSkin> skins = CosmeticManager.selectableSkins(heroName);
        totalSkins = skins.size();
        int slot = 0;
        for (HeroSkin skin : pager.slice(skins)) {
            if (slot >= navRow) break;

            String skinId = skin.getId();
            boolean owned = stats.ownsSkin(heroName, skinId);
            boolean isSelected = skinId.equalsIgnoreCase(selected);
            boolean isPreviewed = previewed != null && skinId.equalsIgnoreCase(previewed);

            List<Component> lore = new ArrayList<>();
            if (skin.getRarity() != null) {
                lore.add(GuiText.component("gui.skins.rarity." + skin.getRarity().name().toLowerCase(Locale.ROOT)));
            }
            if (isPreviewed) {
                lore.add(GuiText.component("gui.skins.previewing-lore"));
            } else if (isSelected) {
                lore.add(GuiText.component("gui.skins.selected-lore"));
            } else if (owned) {
                lore.add(GuiText.component("gui.skins.select-lore"));
            } else if (skinId.equalsIgnoreCase("masterskin")) {
                lore.add(GuiText.component("gui.skins.locked-lore", "level", masterLevel));
            } else {
                lore.add(GuiText.component("gui.skins.locked-unowned-lore"));
            }
            lore.add(GuiText.component("gui.skins.lobby-preview-hint-lore"));
            if (!owned && !isPreviewed && canPreview) {
                lore.add(GuiText.component("gui.skins.preview-hint-lore"));
            }

            Material material = (owned || isPreviewed) ? Material.SPONGE : Material.GRAY_DYE;
            String nameKey = isPreviewed
                    ? "gui.skins.item-name-preview"
                    : owned ? "gui.skins.item-name-owned" : "gui.skins.item-name-locked";

            ItemStack item = ItemBuilder.from(material)
                    .name(GuiText.component(nameKey, "skin", skin.getDisplayName()))
                    .lore(lore)
                    .modelData(HeroConfig.assetKey(heroName), "head", skinId)
                    .build();
            if (isPreviewed || (isSelected && previewed == null)) highlightItem(item);

            inventoryItems.put(slot, item);
            slotToSkin.put(slot, skin);
            if (!owned) lockedSlots.add(slot);
            slot++;
        }

        ItemStack filler = fillerItem();
        for (int i = navRow; i < size; i++) inventoryItems.put(i, filler);
        if (pager.hasPrev()) {
            inventoryItems.put(slotPrev, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.prev-page"))
                    .build());
        }
        inventoryItems.put(slotBack, backItem());
        if (pager.hasNext(totalSkins)) {
            inventoryItems.put(slotNext, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.next-page"))
                    .build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot == slotBack) {
            if (returnTo != null) GUIManager.open(player, returnTo);
            else GUIManager.close(player);
            return;
        }
        if (slot == slotPrev || slot == slotNext) {
            if (slot == slotPrev ? pager.prev() : pager.next(totalSkins)) {
                playClick();
                populate();
                update();
            }
            return;
        }

        HeroSkin skin = slotToSkin.get(slot);
        if (skin == null) return;

        boolean owned = PlayerStatsManager.getStats(player).ownsSkin(heroName, skin.getId());
        if (event.isRightClick()) {
            if (event.isShiftClick() && !owned && player.hasPermission(SkinCommand.PREVIEW_PERMISSION)) {
                applyAdminPreview(player, heroName, skin);
                populate();
                update();
            } else {
                applyLobbyPreview(player, heroName, skin);
            }
            return;
        }
        if (!owned) {
            playError();
            if (!lockedSlots.contains(slot)) {
                populate();
                update();
            }
            return;
        }

        applySelection(player, heroName, skin);
        populate();
        update();
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
