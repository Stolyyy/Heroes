package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Kill effect picker ({@code /killeffect}). Hero effects appear first (grouped by hero), followed by general effects.
 * Left-click equips an unlocked effect (or unequips if already active); right-click previews it in front of you.
 * The Auto button equips {@link KillEffects#AUTO}.
 */
public class KillEffectGUI extends GUI {
    private static final int SIZE = 54, PER_PAGE = 45, SLOT_PREV = 45, SLOT_AUTO = 47, SLOT_NONE = 48, SLOT_CLOSE = 49, SLOT_INFO = 50, SLOT_NEXT = 53;

    /**
     * Per effect: the icon, and whether it is listed with the hero effects. Its text lives in messages.yml under
     * {@code kill-effects.effects.<id>}: {@code description}, plus {@code hero} (the label) for hero effects.
     */
    private record Info(Material icon, boolean hero) {}

    private static final Map<String, Info> INFO = new HashMap<>();

    static {
        // hero effects
        info("shatteredice", Material.BLUE_ICE, true);
        info("missile", Material.FIREWORK_ROCKET, true);
        info("webbed", Material.COBWEB, true);
        info("fragout", Material.TNT, true);
        info("outofthinair", Material.NETHERITE_SWORD, true);
        info("vaporized", Material.END_ROD, true);
        info("kon", Material.FOX_SPAWN_EGG, true);
        info("scoped", Material.SPYGLASS, true);
        info("shieldguillotine", Material.SHIELD, true);
        info("hitandrun", Material.MINECART, true);
        info("carcrush", Material.IRON_TRAPDOOR, true);
        info("masspunch", Material.GLOWSTONE_DUST, true);
        info("sabertoss", Material.REDSTONE_TORCH, true);
        info("monsterdoor", Material.OAK_DOOR, true);
        info("immafirin", Material.BEACON, true);
        info("pincushion", Material.ARROW, true);
        info("soulburst", Material.BLACK_DYE, true);
        info("partysover", Material.CAKE, true);
        info("comicpanel", Material.PAINTING, true);
        info("timedisplacement", Material.LIGHT_BLUE_STAINED_GLASS, true);
        info("sentry", Material.DISPENSER, true);
        info("kraken", Material.INK_SAC, true);
        info("dogpile", Material.WOLF_SPAWN_EGG, true);
        info("ashestoashes", Material.LAVA_BUCKET, true);
        info("tentaclegrasp", Material.NAUTILUS_SHELL, true);
        // general
        info("tradingcard", Material.FILLED_MAP, false);
        info("popupbook", Material.BOOK, false);
        info("curtaincall", Material.RED_BANNER, false);
        info("wantedposter", Material.TARGET, false);
        info("shenron", Material.DRAGON_HEAD, false);
        info("snap", Material.GUNPOWDER, false);
        info("unworthy", Material.MACE, false);
        info("starko", Material.NETHER_STAR, false);
        info("guillotine", Material.IRON_SWORD, false);
        info("bonepile", Material.BONE_BLOCK, false);
        info("blackhole", Material.ENDER_PEARL, false);
        info("abducted", Material.BEACON, false);
        info("growpop", Material.PUFFERFISH, false);
        info("wanted", Material.DEAD_BUSH, false);
        info("freezeframe", Material.ITEM_FRAME, false);
        info("colorsplash", Material.MAGENTA_DYE, false);
        info("bubblybubble", Material.PRISMARINE_CRYSTALS, false);
        info("disintegration", Material.REDSTONE_LAMP, false);
        info("featherscatter", Material.FEATHER, false);
        info("arcadegameover", Material.YELLOW_GLAZED_TERRACOTTA, false);
        info("knockoutko", Material.BELL, false);
        info("plantfoodfeasting", Material.BIG_DRIPLEAF, false);
        info("quicksand", Material.SUSPICIOUS_SAND, false);
        info("sharkattack", Material.COD, false);
        info("constellation", Material.ENDER_EYE, false);
        info("fogenvelop", Material.WHITE_WOOL, false);
        info("jadecrystallize", Material.EMERALD_BLOCK, false);
        info("northstarrecalls", Material.SOUL_TORCH, false);
        info("prismaticlight", Material.AMETHYST_CLUSTER, false);
        info("quillink", Material.WRITABLE_BOOK, false);
        info("fireworks", Material.FIREWORK_STAR, false);
        info("shivermebones", Material.SKELETON_SKULL, false);
        info("spiderverseportal", Material.CRYING_OBSIDIAN, false);
        info("midnightlord", Material.BAT_SPAWN_EGG, false);
        info("ascendant", Material.ELYTRA, false);
        info("cultistritual", Material.CANDLE, false);
        info("solarember", Material.MAGMA_BLOCK, false);
        info("springbloom", Material.FLOWERING_AZALEA, false);
        info("decimation", Material.WITHER_SKELETON_SKULL, false);
    }

    private static void info(String id, Material icon, boolean hero) {
        INFO.put(id, new Info(icon, hero));
    }

    private final Map<Integer, KillEffects.KillEffect> slotToEffect = new HashMap<>();
    private int page = 0;
    private int pages = 1;

    public KillEffectGUI(Player player) {
        super(player, SIZE, GuiText.raw("gui.kill-effects.title"));
    }

    /** Visible hero effects (grouped by hero), then general effects. */
    private List<KillEffects.KillEffect> ordered() {
        List<KillEffects.KillEffect> hero = new ArrayList<>(), general = new ArrayList<>();
        for (KillEffects.KillEffect e : KillEffects.all()) {
            if (!KillEffects.isVisibleTo(player, e)) continue;
            Info i = INFO.get(e.id());
            if (i != null && i.hero()) hero.add(e);
            else general.add(e);
        }
        hero.sort((a, b) -> KillEffects.heroLabel(a).compareToIgnoreCase(KillEffects.heroLabel(b)));
        List<KillEffects.KillEffect> out = new ArrayList<>(hero);
        out.addAll(general);
        return out;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToEffect.clear();
        String equipped = KillEffects.selectedId(player);
        List<KillEffects.KillEffect> all = ordered();
        pages = Math.max(1, (all.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        int slot = 0;
        for (KillEffects.KillEffect e : all.subList(page * PER_PAGE, Math.min(all.size(), (page + 1) * PER_PAGE))) {
            Info info = INFO.get(e.id());
            boolean listed = info != null;
            boolean heroEffect = listed && info.hero();
            boolean on = e.id().equals(equipped);
            boolean unlocked = KillEffects.isUnlocked(player, e);
            List<Component> lore = new ArrayList<>();
            lore.add(heroEffect ? GuiText.component("gui.kill-effects.hero-lore", "hero", KillEffects.heroLabel(e))
                    : GuiText.component("gui.kill-effects.general-lore"));
            if (listed) lore.add(GuiText.component("gui.kill-effects.description-lore", "description",
                    GameConfigManager.getMessageString("kill-effects.effects." + e.id() + ".description")));
            lore.add(Component.empty());
            lore.add(unlockLine(player, e));
            if (unlocked) lore.add(GuiText.component(on ? "gui.kill-effects.equipped-lore" : "gui.kill-effects.equip-lore"));
            lore.add(GuiText.component("gui.kill-effects.preview-lore"));
            String nameKey = on ? "gui.kill-effects.item-name-equipped"
                    : unlocked ? "gui.kill-effects.item-name-unlocked" : "gui.kill-effects.item-name-locked";
            Material icon = listed ? info.icon() : Material.PAPER;
            ItemStack item = ItemBuilder.from(unlocked ? icon : Material.GRAY_DYE)
                    .name(GuiText.component(nameKey, "effect", e.displayName()))
                    .lore(lore)
                    .build();
            if (on) highlightItem(item);
            inventoryItems.put(slot, item);
            slotToEffect.put(slot, e);
            slot++;
        }
        ItemStack none = ItemBuilder.from(Material.BARRIER)
                .name(GuiText.component(equipped == null ? "gui.kill-effects.none-name-equipped" : "gui.kill-effects.none-name"))
                .lore(List.of(GuiText.component(equipped == null ? "gui.kill-effects.none-lore-equipped" : "gui.kill-effects.none-lore")))
                .build();
        if (equipped == null) highlightItem(none);
        inventoryItems.put(SLOT_NONE, none);
        boolean auto = KillEffects.AUTO.equals(equipped);
        List<Component> autoLore = new ArrayList<>(GuiText.lore("gui.kill-effects.auto-lore"));
        autoLore.add(Component.empty());
        autoLore.add(GuiText.component(auto ? "gui.kill-effects.equipped-lore" : "gui.kill-effects.auto-equip-lore"));
        ItemStack autoItem = ItemBuilder.from(Material.COMPARATOR)
                .name(GuiText.component(auto ? "gui.kill-effects.auto-name-equipped" : "gui.kill-effects.auto-name"))
                .lore(autoLore)
                .build();
        if (auto) highlightItem(autoItem);
        inventoryItems.put(SLOT_AUTO, autoItem);
        inventoryItems.put(SLOT_CLOSE, closeItem());
        if (page > 0) inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW)
                .name(GuiText.component("gui.kill-effects.prev-page"))
                .lore(List.of(GuiText.component("gui.kill-effects.page-lore", "page", page, "pages", pages))).build());
        if (page < pages - 1) inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW)
                .name(GuiText.component("gui.kill-effects.next-page"))
                .lore(List.of(GuiText.component("gui.kill-effects.page-lore", "page", page + 2, "pages", pages))).build());
        KillEffects.KillEffect current = KillEffects.get(equipped);
        inventoryItems.put(SLOT_INFO, ItemBuilder.from(Material.BOOK)
                .name(GuiText.component("gui.kill-effects.info-name", "effect",
                        KillEffects.AUTO.equals(equipped) ? GuiText.raw("gui.kill-effects.auto-label")
                                : current != null ? current.displayName() : GuiText.raw("gui.kill-effects.info-none")))
                .lore(List.of(GuiText.component("gui.kill-effects.info-lore")))
                .build());
        fillEmptySlots();
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (event.getClickedInventory() == null || event.getClickedInventory() != inventory) return;
        int slot = event.getSlot();
        if (slot == SLOT_PREV && page > 0) {
            page--;
            playClick();
            refresh();
            return;
        }
        if (slot == SLOT_NEXT && page < pages - 1) {
            page++;
            playClick();
            refresh();
            return;
        }
        if (slot == SLOT_CLOSE) {
            GUIManager.close(player);
            return;
        }
        if (slot == SLOT_AUTO) {
            boolean auto = KillEffects.AUTO.equals(KillEffects.selectedId(player));
            KillEffects.select(player, auto ? null : KillEffects.AUTO);
            if (auto) playClick();
            else playConfirm();
            refresh();
            return;
        }
        if (slot == SLOT_NONE) {
            KillEffects.select(player, null);
            playClick();
            refresh();
            return;
        }
        KillEffects.KillEffect effect = slotToEffect.get(slot);
        if (effect == null) return;
        if (event.isRightClick()) {
            if (!KillEffects.canPreview(player)) {
                playError();
                return;
            }
            GUIManager.close(player);
            String hero = KillEffects.tryPreviewInFront(player, effect, false);
            if (hero != null) {
                player.sendActionBar(GameConfigManager.getMessage("kill-effects.preview.playing",
                        Map.of("effect", effect.displayName(), "hero", hero)));
            }
            return;
        }
        boolean on = effect.id().equals(KillEffects.selectedId(player));
        if (!on && !KillEffects.isUnlocked(player, effect)) {
            playError();
            player.sendMessage(GameConfigManager.getMessage("kill-effects.locked",
                    Map.of("effect", effect.displayName(), "requirement", KillEffects.requirement(effect))));
            return;
        }
        KillEffects.select(player, on ? null : effect.id());
        if (on) playClick();
        else playConfirm();
        refresh();
    }

    /** What unlocks {@code effect}, ticked off once the player has done it ("Free" when nothing is needed). */
    private static Component unlockLine(Player player, KillEffects.KillEffect effect) {
        String requirement = KillEffects.requirement(effect);
        if (!KillEffects.hasEarned(player, effect)) {
            return GuiText.component("gui.kill-effects.locked-lore", "requirement", requirement);
        }
        return requirement == null ? GuiText.component("gui.kill-effects.free-lore")
                : GuiText.component("gui.kill-effects.earned-lore", "requirement", requirement);
    }

    private void refresh() {
        populate();
        update();
    }
}
