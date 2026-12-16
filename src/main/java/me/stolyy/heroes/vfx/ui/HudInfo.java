package me.stolyy.heroes.vfx.ui;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.DoubleJump;
import me.stolyy.heroes.hero.mechanics.HudPosition;
import me.stolyy.heroes.hero.mechanics.JumpDisplayStyle;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * The opt-in jumps + HP readout that rides the action bar (Action Bar Settings, off by default).
 *
 * <p>The action bar can't be moved, so raised positions draw the readout in a pack font whose glyphs
 * are lifted (font/hud_N.json), and centre it on screen with spacer glyphs. Centring needs the pixel
 * width of everything on the bar, measured with the vanilla glyph widths below.
 */
public final class HudInfo {
    private static final Key BASE_FONT = Key.key("minecraft", "hud");
    private static final Key DEFAULT_FONT = Key.key("minecraft", "default");
    private static final String JUMP_READY = "\ue100";
    private static final String JUMP_USED = "\ue101";
    private static final String HEART = "\ue102";
    private static final int ICON_ADVANCE = 10; // 9px icons + 1px spacing
    private static final int SPACE_ADVANCE = 4;

    // Advance widths of vanilla ascii.png glyphs '!'..'~' (rightmost opaque column + 2), measured from 1.21.11.
    private static final String ASCII_WIDTHS =
            "2466662444626266666666666225656766666666466666666666666666464663666665662653666666646666664247";
    private static final int SQUARE_WIDTH = 6; // '■', also in ascii.png

    private HudInfo() {}

    /**
     * The full action bar: {@code bar} (may be null) with the readout added when the player has it on.
     * Null when there is nothing to show.
     */
    public static @Nullable Component compose(Hero hero, @Nullable Component bar) {
        Controller controller = hero.getController();
        if (controller == null || !controller.isPlayer()) return bar;
        PlayerStats stats = PlayerStatsManager.getStats(controller.getUniqueId());
        if (!stats.isHudInfoEnabled()) return bar;

        int lift = HudPosition.clamp(stats.hudLift());
        Segment hud = build(hero, controller, stats, lift);
        if (hud.width() == 0) return bar; // every part it has turned on is empty for this hero

        if (lift == 0) {
            // In line: just follows the primary bar, as before.
            Component spaced = Component.text("  ").append(hud.component());
            return bar == null ? hud.component() : bar.append(spaced);
        }

        // Raised: centre the readout on screen without moving the bar.
        //   [shift (P-H)/2] [hud] [shift -(H+P)/2] [bar]  ->  total width P, so the bar stays centred,
        //   and the hud starts at centre - H/2.
        int p = bar == null ? 0 : width(bar);
        int h = hud.width();
        int lead = (p - h) / 2;
        // Siblings under a style-less root: children inherit their parent's font, so hanging the bar off a
        // spacer would draw "Primary:" in the HUD font, which has no letters (all boxes).
        Component lead1 = shift(lead), back = shift(-(lead + h));
        return bar == null ? Component.textOfChildren(lead1, hud.component(), back)
                : Component.textOfChildren(lead1, hud.component(), back, bar);
    }

    private record Segment(Component component, int width) {}

    private static Segment build(Hero hero, Controller controller, PlayerStats stats, int lift) {
        Key iconFont = lift == 0 ? BASE_FONT : Key.key("minecraft", "hud_" + lift);
        // Raised digits live in the raised font; in line they use the normal font.
        Key digitFont = lift == 0 ? null : iconFont;

        // Parts in order (jumps, passives, HP), joined with a two-space gap.
        java.util.List<Segment> parts = new java.util.ArrayList<>();

        DoubleJump mobility = hero.getMobility();
        if (stats.isHudJumpsEnabled() && mobility != null && mobility.getHudJumpCap() > 0) {
            int cap = mobility.getHudJumpCap();
            int left = Math.min(cap, mobility.getHudJumpsLeft());
            if (stats.jumpDisplayStyle() == JumpDisplayStyle.ICONS) {
                parts.add(new Segment(icon(JUMP_READY.repeat(left) + JUMP_USED.repeat(cap - left), iconFont),
                        ICON_ADVANCE * cap));
            } else {
                String count = Integer.toString(left);
                parts.add(new Segment(icon(left > 0 ? JUMP_READY : JUMP_USED, iconFont)
                        .append(digits(" " + count, digitFont, left > 0 ? NamedTextColor.AQUA : NamedTextColor.GRAY)),
                        ICON_ADVANCE + SPACE_ADVANCE + plainWidth(count)));
            }
        }

        if (stats.isHudPassivesEnabled()) {
            if (mobility != null) addPassive(parts, mobility.passiveHud(hero), iconFont, digitFont);
            for (Ability passive : hero.getPassiveAbilities()) addPassive(parts, passive.passiveHud(hero), iconFont, digitFont);
        }

        if (stats.isHudHpEnabled()) {
            LivingEntity body = controller.getEntity();
            AttributeInstance maxAttr = body.getAttribute(Attribute.MAX_HEALTH);
            int max = (int) Math.ceil(maxAttr != null ? maxAttr.getValue() : body.getHealth());
            int hp = (int) Math.ceil(body.getHealth());
            String hpText = Integer.toString(hp);
            parts.add(new Segment(icon(HEART, iconFont).append(digits(" " + hpText, digitFont, hpColor(hp, max))),
                    ICON_ADVANCE + SPACE_ADVANCE + plainWidth(hpText)));
        }

        Component out = Component.empty();
        int width = 0;
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out = out.append(digits("  ", digitFont, NamedTextColor.WHITE));
                width += 2 * SPACE_ADVANCE;
            }
            out = out.append(parts.get(i).component());
            width += parts.get(i).width();
        }
        return new Segment(out, width);
    }

    private static void addPassive(java.util.List<Segment> parts, @Nullable PassiveHud passive,
                                   Key iconFont, @Nullable Key digitFont) {
        if (passive == null || passive.repeat() <= 0) return;
        char glyph = passive.icon().glyph(passive.alwaysLit() ? 1f : passive.fill());
        Component c = icon(String.valueOf(glyph).repeat(passive.repeat()), iconFont);
        int width = passive.icon().advance * passive.repeat();
        if (passive.count() >= 0) {
            String n = Integer.toString(passive.count());
            c = c.append(digits(" " + n, digitFont, passive.fill() >= 1f && passive.count() > 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY));
            width += SPACE_ADVANCE + plainWidth(n);
        }
        parts.add(new Segment(c, width));
    }

    private static Component icon(String glyphs, Key font) {
        return Component.text(glyphs, NamedTextColor.WHITE).font(font);
    }

    private static Component digits(String text, @Nullable Key font, NamedTextColor color) {
        Component c = Component.text(text, color);
        // Always set a font: these hang off an icon, and would otherwise inherit its glyph-only font.
        return c.font(font == null ? DEFAULT_FONT : font);
    }

    private static NamedTextColor hpColor(int hp, int max) {
        if (max <= 0) return NamedTextColor.GREEN;
        double fraction = hp / (double) max;
        if (fraction < 1.0 / 3) return NamedTextColor.RED;
        if (fraction < 2.0 / 3) return NamedTextColor.YELLOW;
        return NamedTextColor.GREEN;
    }

    /** Spacer glyphs (font/hud.json) adding up to {@code px}; negative moves left. */
    private static Component shift(int px) {
        if (px == 0) return Component.empty();
        StringBuilder sb = new StringBuilder();
        int base = px < 0 ? 0xE110 : 0xE118;
        int rest = Math.abs(px);
        for (int bit = 7; bit >= 0; bit--) {
            int step = 1 << bit;
            while (rest >= step) {
                sb.append((char) (base + bit));
                rest -= step;
            }
        }
        return Component.text(sb.toString()).font(BASE_FONT);
    }

    /** Pixel width of a default-font component on the action bar. */
    private static int width(Component component) {
        return plainWidth(PlainTextComponentSerializer.plainText().serialize(component));
    }

    private static int plainWidth(String text) {
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') w += SPACE_ADVANCE;
            else if (c >= '!' && c <= '~') w += ASCII_WIDTHS.charAt(c - '!') - '0';
            else if (c == '\u25a0') w += SQUARE_WIDTH;
            else w += 6;
        }
        return w;
    }
}
