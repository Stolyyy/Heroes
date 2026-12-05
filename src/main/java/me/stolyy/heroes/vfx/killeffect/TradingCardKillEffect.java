package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;

/**
 * Trading Card (general): a blank holo card whirls round them and stops facing whoever's effect it is - and they've
 * been printed onto it: their head the portrait, their hero's name on top, their name in the box. A red K.O. stamp
 * slams down on it. Then it lifts and flips to its back, a booster pack rises out of the ground, the card slides in,
 * the pack crimps shut, hops, spins - and it's collected. All Hero4Pack {@code killeffect_tradingcard_*} models.
 */
final class TradingCardKillEffect implements KillEffects.KillEffect {
    /** The card model is 10 x 14 units (40 x 56 px); this makes it 1.875 x 2.625 blocks. */
    private static final float CARD = 3f;
    private static final float PX = 10 * CARD / 16 / 40; // one of the card's pixels, in blocks
    private static final float FRONT = (8.2f / 16 - 0.5f) * CARD; // the card's face, in front of its middle
    private static final float ART_Y = (56 - 22.5f) * PX, NAME_Y = (56 - 8.5f) * PX, INFO_Y = (56 - 43f) * PX;
    private static final float PORTRAIT = 0.5f, NAME_SIZE = 0.7f, INFO_SIZE = 0.55f;
    private static final float KO_X = 0.42f, KO_Y = 1.15f, KO_SIZE = 1.05f, KO_TILT = -14;
    private static final float PACK = 3f;
    /** The pack's top (15 units up): the card's lifted so its bottom clears that. */
    private static final float LIFT = 15 * PACK / 16 + 0.2f;

    private static final int SPIN = 14, PRINT = SPIN, STAMP = PRINT + 10, FLIP = STAMP + 12, FLIP_IN = 8,
            PACK_UP = FLIP + 4, PACK_IN = 7, SLIDE = FLIP + FLIP_IN + 3, SLIDE_IN = 8, SEAL = SLIDE + SLIDE_IN + 1,
            HOP = SEAL + 6, HOP_IN = 10, END = HOP + HOP_IN + 1;
    private static final float SPIN_FROM = -630; // degrees: one and three-quarter turns, starting edge-on

    @Override
    public String id() {
        return "tradingcard";
    }

    @Override
    public String displayName() {
        return "Trading Card";
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        Player owner = KillFx.owner;
        float face = at.getYaw();
        if (owner != null) {
            Vector to = owner.getLocation().toVector().subtract(at.toVector());
            if (to.getX() * to.getX() + to.getZ() * to.getZ() > 0.01) face = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        }
        // what's printed on it: their hero, their head, their name
        String heroKey = KillFx.previewHero;
        if (heroKey == null && victim instanceof Player p) heroKey = HeroManager.getHeroName(p);
        String hero = heroKey != null ? HeroConfig.formatName(heroKey) : victim.getName();
        ItemStack head = body.getEquipment().getHelmet();
        if (head == null || head.getType().isAir()) head = KillFx.head(victim);
        ItemStack portrait = head.clone();
        String name = victim.getName();
        float f = face;
        KillFx.afterLanding(body, at, velocity, 60, b -> run(b, f, hero, name, portrait));
    }

    private void run(ArmorStand body, float face, String hero, String name, ItemStack portraitItem) {
        body.setGravity(false);
        body.setVelocity(new Vector());
        Location spot = body.getLocation();
        spot.setYaw(0);
        spot.setPitch(0);
        World w = spot.getWorld();
        Location mid = spot.clone().add(0, 1.3, 0);

        ItemDisplay card = display(w, spot, "card");
        card.setTransformationMatrix(cardM(0, face + SPIN_FROM, 0.05f));
        ItemDisplay[] portrait = {null}, ko = {null}, pack = {null};
        TextDisplay[] title = {null}, info = {null};
        KillFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1.4f, 0.8f);
        KillFx.sound(mid, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1.0f, 1.6f);

        KillFx.loop(t -> {
            if (!card.isValid()) return cleanup(body, card, portrait[0], ko[0], pack[0], title[0], info[0]);

            // ---- the card whirls round them, growing, slowing, stopping square on
            if (t <= SPIN) {
                double k = t / (double) SPIN;
                double ease = 1 - Math.pow(1 - k, 3);
                float angle = face + (float) (SPIN_FROM * (1 - ease));
                float size = (float) Math.min(1, 0.05 + k * 1.6);
                place(card, cardM(0, angle, size), 1);
                if (t % 4 == 0) KillFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1.0f, 1.2f + t * 0.03f);
            }

            // ---- *flash* - they're printed on it
            if (t == PRINT) {
                if (body.isValid()) body.remove();
                w.spawnParticle(Particle.END_ROD, mid, 14, 0.5, 0.7, 0.1, 0.05);
                KillFx.sound(mid, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 2.0f);
                KillFx.sound(mid, Sound.BLOCK_NOTE_BLOCK_CHIME, 1.2f, 1.6f);
                portrait[0] = w.spawn(spot, ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(portraitItem);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                    d.setViewRange(2f);
                    d.setTransformationMatrix(portraitM(0, face, 1, 0.05f));
                });
                title[0] = text(w, spot, Component.text(hero, TextColor.color(60, 36, 14), TextDecoration.BOLD));
                title[0].setTransformationMatrix(textM(0, face, 1, NAME_Y, NAME_SIZE));
                info[0] = text(w, spot, Component.text(name, TextColor.color(110, 90, 60), TextDecoration.ITALIC));
                info[0].setTransformationMatrix(textM(0, face, 1, INFO_Y, INFO_SIZE));
            } else if (t == PRINT + 1 && portrait[0] != null) {
                place(portrait[0], portraitM(0, face, 1, 1), 3);
            }

            // ---- K.O.!
            if (t == STAMP) {
                ko[0] = display(w, spot, "ko");
                ko[0].setTransformationMatrix(koM(0, face, 1, 2.2f));
            } else if (t == STAMP + 1 && ko[0] != null) {
                place(ko[0], koM(0, face, 1, 1), 2);
            } else if (t == STAMP + 3) {
                KillFx.sound(mid, Sound.BLOCK_WOOD_PLACE, 1.6f, 0.6f);
                KillFx.sound(mid, Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, 1.4f, 0.8f);
                KillFx.sound(mid, Sound.BLOCK_ANVIL_LAND, 0.4f, 1.8f);
            }

            // ---- it lifts, and flips to show its back
            if (t > FLIP && t <= FLIP + FLIP_IN) {
                double k = (t - FLIP) / (double) FLIP_IN;
                double ease = k * k * (3 - 2 * k);
                placeCard(card, portrait[0], title[0], info[0], ko[0], (float) (LIFT * ease), face + (float) (180 * ease), 1, 1);
                if (t == FLIP + 1) KillFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1.4f, 1.0f);
            }

            // ---- a booster pack rises out of the ground
            if (t == PACK_UP) {
                pack[0] = display(w, spot, "pack_open");
                pack[0].setTransformationMatrix(packM(face, 0.02f, 1, 0, 0));
                KillFx.sound(spot, Sound.ITEM_BUNDLE_INSERT, 1.4f, 0.8f);
            } else if (t > PACK_UP && t <= PACK_UP + PACK_IN && pack[0] != null) {
                double k = (t - PACK_UP) / (double) PACK_IN;
                place(pack[0], packM(face, (float) (1 - Math.pow(1 - k, 3)), 1, 0, 0), 1);
            }

            // ---- the card slides in
            if (t > SLIDE && t <= SLIDE + SLIDE_IN) {
                double k = (t - SLIDE) / (double) SLIDE_IN;
                double ease = k * k;
                float y = (float) (LIFT + (0.15 - LIFT) * ease);
                placeCard(card, portrait[0], title[0], info[0], ko[0], y, face + 180, (float) (1 - 0.06 * ease), 1);
                if (t == SLIDE + SLIDE_IN) KillFx.sound(spot, Sound.ITEM_BUNDLE_INSERT, 1.6f, 1.2f);
            }

            // ---- and it's sealed
            if (t == SEAL && pack[0] != null) {
                for (Display d : new Display[]{card, portrait[0], ko[0], title[0], info[0]}) if (d != null) d.remove();
                pack[0].setItemStack(item("pack_sealed"));
                place(pack[0], packM(face, 0.9f, 1.1f, 0, 0), 1);
                KillFx.sound(spot, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1.6f, 1.2f);
                KillFx.sound(spot, Sound.ITEM_BUNDLE_DROP_CONTENTS, 1.2f, 1.4f);
            } else if (t == SEAL + 2 && pack[0] != null) {
                place(pack[0], packM(face, 1, 1, 0, 0), 3);
            }

            // ---- it hops, spins and is collected
            if (t > HOP && t <= HOP + HOP_IN && pack[0] != null) {
                double k = (t - HOP) / (double) HOP_IN;
                float y = (float) (1.6 * Math.sin(k * Math.PI * 0.8));
                float size = (float) (k < 0.6 ? 1 : 1 - (k - 0.6) / 0.4);
                place(pack[0], packM(face, Math.max(0.01f, size), Math.max(0.01f, size), y, (float) (360 * k)), 1);
                if (t == HOP + 1) KillFx.sound(spot, Sound.ENTITY_ITEM_PICKUP, 1.4f, 0.8f);
            }
            if (t >= END) {
                Location top = spot.clone().add(0, 1.8, 0);
                w.spawnParticle(Particle.END_ROD, top, 12, 0.2, 0.2, 0.2, 0.08);
                w.spawnParticle(Particle.FIREWORK, top, 8, 0.1, 0.1, 0.1, 0.08);
                KillFx.sound(top, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.6f);
                KillFx.sound(top, Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, 1.8f);
                return cleanup(body, card, portrait[0], ko[0], pack[0], title[0], info[0]);
            }
            return true;
        });
    }

    private static boolean cleanup(ArmorStand body, Display... ds) {
        if (body.isValid()) body.remove();
        for (Display d : ds) if (d != null) d.remove();
        return false;
    }

    // ------------------------------------------------------------------ where things are

    /** The card's frame: its bottom middle {@code y} over the feet, turned to {@code angle}, at {@code size}. */
    private static Matrix4f base(float y, float angle, float size) {
        return new Matrix4f().translate(0, y, 0).rotateY((float) Math.toRadians(-angle)).scale(size);
    }

    /** The card itself; the trailing half-turn undoes the one item displays add, so its front really faces front. */
    private static Matrix4f cardM(float y, float angle, float size) {
        return base(y, angle, size).scale(CARD).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    /** Their head, flattened onto the art window ({@code grow} of its full size). */
    private static Matrix4f portraitM(float y, float angle, float size, float grow) {
        float s = PORTRAIT * grow;
        return base(y, angle, size).translate(0, ART_Y, FRONT + 0.04f).scale(s, s, s * 0.12f);
    }

    private static Matrix4f textM(float y, float angle, float size, float at, float textSize) {
        return base(y, angle, size).translate(0, at, FRONT + 0.012f).scale(textSize);
    }

    private static Matrix4f koM(float y, float angle, float size, float grow) {
        return base(y, angle, size).translate(KO_X, KO_Y, FRONT + 0.03f)
                .rotateZ((float) Math.toRadians(KO_TILT)).scale(KO_SIZE * grow).rotateY((float) Math.PI);
    }

    /** The pack: {@code high} of its height risen, {@code wide} of its width, hopped {@code y}, spun {@code spin}. */
    private static Matrix4f packM(float face, float high, float wide, float y, float spin) {
        return new Matrix4f().translate(0, y, 0).rotateY((float) Math.toRadians(-face - spin))
                .scale(PACK * wide, PACK * high, PACK * wide).translate(0, 0.5f, 0).rotateY((float) Math.PI);
    }

    /** The card and everything printed on it, moved together. */
    private static void placeCard(ItemDisplay card, ItemDisplay portrait, TextDisplay title, TextDisplay info,
                                  ItemDisplay ko, float y, float angle, float size, int ticks) {
        place(card, cardM(y, angle, size), ticks);
        if (portrait != null) place(portrait, portraitM(y, angle, size, 1), ticks);
        if (title != null) place(title, textM(y, angle, size, NAME_Y, NAME_SIZE), ticks);
        if (info != null) place(info, textM(y, angle, size, INFO_Y, INFO_SIZE), ticks);
        if (ko != null) place(ko, koM(y, angle, size, 1), ticks);
    }

    // ------------------------------------------------------------------ spawning

    private static ItemStack item(String model) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "killeffect_tradingcard_" + model));
        return it;
    }

    private static ItemDisplay display(World w, Location spot, String model) {
        ItemStack it = item(model);
        return w.spawn(spot, ItemDisplay.class, d -> {
            KillFx.tag(d);
            d.setItemStack(it);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setViewRange(2f);
        });
    }

    private static TextDisplay text(World w, Location spot, Component c) {
        return w.spawn(spot, TextDisplay.class, d -> {
            KillFx.tag(d);
            d.text(c);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            d.setShadowed(false);
            d.setSeeThrough(false);
            d.setBillboard(Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(2f);
        });
    }

    private static void place(Display d, Matrix4f m, int ticks) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformationMatrix(m);
    }
}
