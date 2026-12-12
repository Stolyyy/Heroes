package me.stolyy.heroes.npc.types;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.npc.Npc;
import me.stolyy.heroes.npc.NpcConfig;
import me.stolyy.heroes.npc.NpcService;
import me.stolyy.heroes.npc.NpcServiceProvider;
import me.stolyy.heroes.npc.NpcTextLines;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.gui.BugCharmsGUI;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import me.stolyy.heroes.vfx.ui.gui.HeroInfoGUI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

import java.util.Locale;

/** Lobby display NPC that selects its hero on left-click and opens {@link HeroInfoGUI} on right-click. */
public class HeroDisplayNpc extends Npc {

    private static final String ID_PREFIX = "hero_display_";

    private final String heroName;
    private final String displayName;
    private final NpcConfig.ArmorData armorData;
    /** The hero's name above the NPC, seen by everyone; the level line under it is per viewer ({@code HeroNpcLevelTags}). */
    private TextDisplay nameLine;

    public HeroDisplayNpc(NpcConfig.HeroNpcData data) {
        super(ID_PREFIX + data.id(), data.location());
        this.heroName = data.hero().toLowerCase(Locale.ROOT);
        this.displayName = data.name();
        this.armorData = data.armor();
    }

    public String getHeroName() {
        return heroName;
    }

    /** An admin-only hero stands in the lobby for ops only: everyone else sees neither the NPC nor its lines. */
    public boolean isHiddenFrom(Player viewer) {
        return HeroConfig.isAdminOnly(heroName) && !viewer.isOp();
    }

    /** Shows the name line to {@code viewer} or hides it, to match the NPC under it. */
    public void refreshNameLine(Player viewer) {
        if (isHiddenFrom(viewer)) viewer.hideEntity(Heroes.getInstance(), nameLine);
        else viewer.showEntity(Heroes.getInstance(), nameLine);
    }

    @Override
    public void spawn() {
        NpcService service = NpcServiceProvider.get();
        if (!service.isAvailable()) return;

        handle = service.create(id, location);
        if (handle == null) return;

        service.setDisplayName(handle, displayName);
        applyArmorFromConfig(service);

        service.setShowInTab(handle, false);
        // The name is the text line below, as on the queue NPCs. A real nameplate would also carry the lobby
        // scoreboard's below-name line, which reads 0 for an NPC.
        service.setNameplateVisible(handle, false);
        service.setTurnToPlayer(handle, true);
        service.setHiddenFrom(handle, this::isHiddenFrom);
        service.spawn(handle);

        nameLine = NpcTextLines.spawn(location, 0,
                MiniMessage.miniMessage().deserialize(displayName).decorate(TextDecoration.BOLD),
                DisplayTags.HERO_NPC_NAME);
        // Hidden until refreshNameLine shows it to an op, so nobody else catches it for a moment on joining.
        if (HeroConfig.isAdminOnly(heroName)) nameLine.setVisibleByDefault(false);
    }

    @Override
    public void despawn() {
        if (nameLine != null) {
            if (nameLine.isValid()) nameLine.remove();
            nameLine = null;
        }
        super.despawn();
    }

    private void applyArmorFromConfig(NpcService service) {
        if (armorData == null) return;

        ItemStack helmet = buildHelmet();
        ItemStack chest = buildColoredArmor(Material.LEATHER_CHESTPLATE);
        ItemStack legs = buildColoredArmor(Material.LEATHER_LEGGINGS);
        ItemStack boots = buildColoredArmor(Material.LEATHER_BOOTS);

        service.setEquipment(handle, helmet, chest, legs, boots, null);
    }

    private ItemStack buildHelmet() {
        if (armorData == null || armorData.head() == null) return null;

        NpcConfig.HeadData head = armorData.head();
        if (head.hero() == null || head.texture() == null || head.skin() == null) {
            throw new IllegalStateException("Incomplete head config for HeroDisplayNpc '" + heroName + "'");
        }

        return ItemBuilder.from(Material.SPONGE)
                .modelData(head.hero(), head.texture(), head.skin())
                .build();
    }

    private ItemStack buildColoredArmor(Material material) {
        if (armorData == null || armorData.color() == null) {
            return new ItemStack(material);
        }

        ItemStack item = new ItemStack(material);
        item.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(armorData.color()));
        return item;
    }

    @Override
    public void handleInteraction(Player player) {
        if (isHiddenFrom(player)) return;
        if (heroName.equalsIgnoreCase("bug")) {
            GUIManager.open(player, new BugCharmsGUI(player));
            player.sendMessage(Component.text("Configure Bug's charms!", NamedTextColor.LIGHT_PURPLE));
        }
        HeroManager.selectHero(player, heroName);
    }

    @Override
    public void handleSecondaryInteraction(Player player) {
        if (isHiddenFrom(player)) return;
        GUIManager.open(player, new HeroInfoGUI(player, heroName, null));
    }
}
