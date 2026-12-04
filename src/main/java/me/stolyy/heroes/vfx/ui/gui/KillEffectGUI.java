package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
 * Kill effect picker ({@code /killeffect}). Hero effects appear first (grouped by hero), followed by general effects.
 * Left-click equips an unlocked effect (or unequips if already active); right-click previews it in front of you.
 */
public class KillEffectGUI extends GUI {
    private static final int SIZE = 54, PER_PAGE = 45, SLOT_PREV = 45, SLOT_NONE = 48, SLOT_CLOSE = 49, SLOT_INFO = 50, SLOT_NEXT = 53;

    /** Per effect: the icon, the hero it belongs to (null = general), and a one-line description. */
    private record Info(Material icon, @Nullable String hero, String blurb) {}

    private static final Map<String, Info> INFO = new HashMap<>();

    static {
        // hero effects
        info("freeze", Material.BLUE_ICE, "Cryomancer", "Frozen solid, then shattered.");
        info("missile", Material.FIREWORK_ROCKET, "Tinman", "A Noob Seeking Missile blows them into guts.");
        info("webbed", Material.COBWEB, "Spooderman", "Cocooned - then a giant spooder buddy drops in and takes them.");
        info("fragout", Material.TNT, "Skullfire", "A perfect grenade toss - just a flaming skull left.");
        info("swallowed", Material.ENDER_EYE, "Voidcrawler", "Sucked down into the void.");
        info("vaporized", Material.END_ROD, "Karakot", "A flash - just a glowing outline left.");
        info("kon", Material.FOX_SPAWN_EGG, "Pokita", "The Fox Devil snaps them up.");
        info("scoped", Material.SPYGLASS, "Railgunner", "A rail shot takes the head clean off.");
        info("shieldguillotine", Material.SHIELD, "Sgt", "Knocked flat - the shield drops on the neck.");
        info("hitandrun", Material.MINECART, "Botmon", "The Botmobile takes them for a ride - into a wall.");
        info("carcrush", Material.IRON_TRAPDOOR, "Bulk", "A car lands on their head. Splat.");
        info("masspunch", Material.GLOWSTONE_DUST, "Flush", "A time remnant's Infinite Mass Punch.");
        info("sabertoss", Material.REDSTONE_TORCH, "Marauder", "A lightsaber cuts them in half.");
        info("monsterdoor", Material.OAK_DOOR, "MrMonster", "Hands from a monster door rip them apart.");
        info("immafirin", Material.BEACON, "Shoop", "IMMA FIRIN - disintegrated from the sky.");
        info("markofdeath", Material.WITHER_ROSE, "Voidcrawler", "Marked for death - then it detonates.");
        info("pincushion", Material.ARROW, "GreenHood", "A volley of arrows - they drop to their knees.");
        info("soulburst", Material.BLACK_DYE, "Bug", "They crack like a shell, bleed void - and their soul floats free.");
        info("partysover", Material.CAKE, "CakeMonster", "Caged in a giant birthday cake - that explodes.");
        info("comicpanel", Material.PAPER, "Redpool", "SHHNK! A comic panel - and they come apart.");
        info("timedisplacement", Material.LIGHT_BLUE_STAINED_GLASS, "Tinmanator", "An electric sphere - and they're gone. A crater's left.");
        info("ashestoashes", Material.LAVA_BUCKET, "Tinmanator", "Thumbs up - and they sink into the molten ash. Goodbye.");
        info("sentry", Material.DISPENSER, "Punishgers", "A minigun turret juggles them in the air.");
        info("kraken", Material.INK_SAC, "Gravy Jones", "A tentacle squeezes them and drags them under.");
        info("tentaclegrasp", Material.NAUTILUS_SHELL, "Gravy Jones", "A tentacle wraps them up and pulls them down.");
        info("dogpile", Material.WOLF_SPAWN_EGG, "Pug", "Buried under a wriggling heap of mini pugs.");
        // general
        info("snap", Material.GUNPOWDER, null, "*snap* - they crumble away into dust.");
        info("unworthy", Material.MACE, null, "Mjolnir lands on their head. Then the lightning.");
        info("starko", Material.NETHER_STAR, null, "Launched into the distance - ding!");
        info("anvil", Material.ANVIL, null, "An anvil flattens them into a pancake.");
        info("guillotine", Material.IRON_SWORD, null, "Drum roll... and off with their head.");
        info("bonepile", Material.BONE_BLOCK, null, "They collapse into a heap of bones.");
        info("blackhole", Material.ENDER_PEARL, null, "Pulled into a black hole.");
        info("abducted", Material.BEACON, null, "Beamed up by a UFO.");
        info("shrinkray", Material.SLIME_BALL, null, "Zapped down to nothing - pop.");
        info("growpop", Material.PUFFERFISH, null, "They puff up and POP.");
        info("shark", Material.PRISMARINE_SHARD, null, "Dun dun... dun dun... CHOMP.");
        info("wreckingball", Material.IRON_CHAIN, null, "A wrecking ball swings in and sends them flying.");
        info("wanted", Material.DEAD_BUSH, null, "A tumbleweed, a distant shot - and their WANTED poster: COLLECTED.");
        info("bubble", Material.HEART_OF_THE_SEA, null, "Floated off in a bubble - pop. Just the head comes back down.");
        info("freezeframe", Material.ITEM_FRAME, null, "*record scratch* - frozen, framed, and a title slams in.");
        info("soulrip", Material.SOUL_LANTERN, null, "They arch back as their soul is torn out of them.");
        info("headrocket", Material.FIREWORK_ROCKET, null, "Their head blasts off like a rocket. The body just slumps.");
        info("colorsplash", Material.MAGENTA_DYE, null, "They swell up and POP - paint splats everywhere.");
        info("bubblybubble", Material.PRISMARINE_CRYSTALS, null, "Popped like bubbles, one piece at a time.");
        info("disintegration", Material.REDSTONE_LAMP, null, "Digitally disintegrated, pixel by pixel.");
        info("featherscatter", Material.FEATHER, null, "They burst into a cloud of feathers.");
        info("arcadegameover", Material.YELLOW_GLAZED_TERRACOTTA, null, "Waka waka - eaten. GAME OVER.");
        info("knockoutko", Material.BELL, null, "Knocked flat. K.O.!");
        info("plantfoodfeasting", Material.BIG_DRIPLEAF, null, "A carnivorous plant snaps them up.");
        info("quicksand", Material.SUSPICIOUS_SAND, null, "Sucked down into quicksand.");
        info("sharkattack", Material.COD, null, "A shark bursts up and drags them under.");
        info("constellation", Material.ENDER_EYE, null, "Planets orbit - and they scatter into the stars.");
        info("fogenvelop", Material.WHITE_WOOL, null, "A mystical fog wraps them up - and they're gone.");
        info("jadecrystallize", Material.EMERALD_BLOCK, null, "Turned to jade, then cracked apart.");
        info("northstarrecalls", Material.NETHER_STAR, null, "Their light goes out - and they're gone.");
        info("prismaticlight", Material.AMETHYST_CLUSTER, null, "Spun into a prism of light.");
        info("quillink", Material.FEATHER, null, "A quill writes them out of the story.");
        info("fireworks", Material.FIREWORK_STAR, null, "Rocketed into the sky - and a skull lights it up.");
    }

    private static void info(String id, Material icon, @Nullable String hero, String blurb) {
        INFO.put(id, new Info(icon, hero, blurb));
    }

    private final Map<Integer, KillEffects.KillEffect> slotToEffect = new HashMap<>();
    private int page = 0;
    private int pages = 1;

    public KillEffectGUI(Player player) {
        super(player, SIZE, Component.text("Kill Effects"));
    }

    /** Visible hero effects (grouped by hero), then general effects. */
    private List<KillEffects.KillEffect> ordered() {
        List<KillEffects.KillEffect> hero = new ArrayList<>(), general = new ArrayList<>();
        for (KillEffects.KillEffect e : KillEffects.all()) {
            if (!KillEffects.isVisibleTo(player, e)) continue;
            Info i = INFO.get(e.id());
            if (i != null && i.hero() != null) hero.add(e);
            else general.add(e);
        }
        hero.sort((a, b) -> INFO.get(a.id()).hero().compareToIgnoreCase(INFO.get(b.id()).hero()));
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
            Info info = INFO.getOrDefault(e.id(), new Info(Material.PAPER, null, ""));
            boolean on = e.id().equals(equipped);
            boolean unlocked = KillEffects.isUnlocked(player, e);
            List<Component> lore = new ArrayList<>();
            lore.add(plain(info.hero() != null ? info.hero() + "'s kill effect" : "General", info.hero() != null ? NamedTextColor.GOLD : NamedTextColor.GRAY));
            if (!info.blurb().isEmpty()) lore.add(plain(info.blurb(), NamedTextColor.GRAY));
            lore.add(Component.empty());
            if (!unlocked) lore.add(plain("Locked - reach " + KillEffects.requirement(e), NamedTextColor.RED));
            else lore.add(on ? plain("Equipped - click to take off", NamedTextColor.GREEN) : plain("Left-click to equip", NamedTextColor.YELLOW));
            lore.add(plain("Right-click to preview", NamedTextColor.AQUA));
            ItemStack item = ItemBuilder.from(unlocked ? info.icon() : Material.GRAY_DYE)
                    .name(Component.text(e.displayName(), on ? NamedTextColor.GREEN : unlocked ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY)
                            .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, on))
                    .lore(lore)
                    .build();
            if (on) highlightItem(item);
            inventoryItems.put(slot, item);
            slotToEffect.put(slot, e);
            slot++;
        }
        ItemStack none = ItemBuilder.from(Material.BARRIER)
                .name(Component.text("None", equipped == null ? NamedTextColor.GREEN : NamedTextColor.RED).decoration(TextDecoration.ITALIC, false))
                .lore(List.of(plain(equipped == null ? "No kill effect equipped" : "Click to take your kill effect off", NamedTextColor.GRAY)))
                .build();
        if (equipped == null) highlightItem(none);
        inventoryItems.put(SLOT_NONE, none);
        inventoryItems.put(SLOT_CLOSE, closeItem());
        if (page > 0) inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW)
                .name(Component.text("Previous page", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false))
                .lore(List.of(plain("Page " + page + " of " + pages, NamedTextColor.GRAY))).build());
        if (page < pages - 1) inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW)
                .name(Component.text("Next page", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false))
                .lore(List.of(plain("Page " + (page + 2) + " of " + pages, NamedTextColor.GRAY))).build());
        KillEffects.KillEffect current = KillEffects.get(equipped);
        inventoryItems.put(SLOT_INFO, ItemBuilder.from(Material.BOOK)
                .name(Component.text("Equipped: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                        .append(Component.text(current != null ? current.displayName() : "None", NamedTextColor.AQUA)))
                .lore(List.of(plain("Plays on final eliminations and match-winning kills.", NamedTextColor.GRAY)))
                .build());
        fillEmptySlots();
    }

    private static Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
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
                player.sendActionBar(Component.text(effect.displayName() + " on " + hero, NamedTextColor.GRAY));
            }
            return;
        }
        boolean on = effect.id().equals(KillEffects.selectedId(player));
        if (!on && !KillEffects.isUnlocked(player, effect)) {
            playError();
            player.sendMessage(Component.text(effect.displayName() + " unlocks at "
                    + KillEffects.requirement(effect) + ".", NamedTextColor.RED));
            return;
        }
        KillEffects.select(player, on ? null : effect.id());
        if (on) playClick();
        else playConfirm();
        refresh();
    }

    private void refresh() {
        populate();
        update();
    }
}
