package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity;
import net.kyori.adventure.text.Component;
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
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Crack the Shard: opening a Skin Shard. The Smash crystal (in the shard's rarity colour) floats up in front of the
 * player over a turning ray burst, takes three hits that crack it, and shatters - pieces fly at the camera - into a
 * card that spins and lands face up: the skin's head, the skin's name, the hero and the rarity. Rare adds confetti;
 * Legendary adds a bigger burst and the skin itself rising out of the ground beside the card to pose.
 * Only the opening player sees it (and hears it). Crouch to skip. Hero4Pack {@code shardpull_*}, every piece drawn
 * for 20 px a block. Lives with the kill effects for their display plumbing and crash cleanup.
 */
public final class ShardPullAnimation {
    private static final float PX = 1 / 20f;
    /** The 3D crystal model's scale: 0.8 puts it at 20 px a block, like everything else. */
    private static final float MODEL = 0.8f;
    private static final float RAYS = 64 * PX, CARD = 64 * PX, FRAG = 8 * PX;
    /** Where things sit on the card (blocks from the card's centre; the card is 40 x 56 px in a 64 px canvas). */
    private static final float NAME_Y = (32 - 10.5f) * CARD / 64, ART_Y = (32 - 26) * CARD / 64,
            HERO_Y = (32 - 43) * CARD / 64, RARITY_Y = (32 - 48.5f) * CARD / 64;
    private static final float PORTRAIT = 0.5f, LINE = 0.25f, FRONT = 0.015f;
    private static final TextColor INK = TextColor.color(60, 44, 30);

    private static final int APPEAR = 10, HIT1 = 22, HIT_GAP = 12, SHATTER = HIT1 + HIT_GAP * 2 + 14, SPIN = 26,
            REVEAL = SHATTER + SPIN, OUT_IN = 8;

    private static final Map<UUID, Runnable> ACTIVE = new HashMap<>();

    private ShardPullAnimation() {}

    /** Plays the pull for {@code player}; {@code announce} runs once the card is revealed (or the pull is skipped). */
    public static void play(Player player, String heroId, HeroSkin skin, Rarity rarity, Runnable announce) {
        play(player, heroId, skin, rarity, announce, false);
    }

    /**
     * The skin gallery's preview: no crystal - the card spins straight in and the skin rises beside it (as a
     * Legendary pull does, whatever the rarity), and it stays up a little longer.
     */
    public static void preview(Player player, String heroId, HeroSkin skin, Rarity rarity) {
        play(player, heroId, skin, rarity, () -> {}, true);
    }

    private static void play(Player player, String heroId, HeroSkin skin, Rarity rarity, Runnable announce, boolean preview) {
        Runnable previous = ACTIVE.remove(player.getUniqueId());
        if (previous != null) previous.run();

        String r = rarity.name().toLowerCase(java.util.Locale.ROOT);
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        dir.normalize();
        Location spot = player.getLocation().add(dir.clone().multiply(3.6)).add(0, 1.5, 0);
        spot.setYaw(0);
        spot.setPitch(0);
        Vector to = player.getLocation().toVector().subtract(spot.toVector());
        float face = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        World w = spot.getWorld();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int hold = preview ? 140 : switch (rarity) { case RARE -> 50; case LEGENDARY -> 85; };
        boolean showSkin = preview || rarity == Rarity.LEGENDARY;
        int t0 = preview ? SHATTER - 1 : 0; // a preview starts at the shatter (the loop's first tick is 1), no crystal
        // a preview is quick: the card flips in fast and the skin comes straight up with it, no build-up
        int spinT = preview ? 7 : SPIN, reveal = SHATTER + spinT, lift = preview ? 0 : 18, rise = preview ? 1 : 6,
                riseT = preview ? 6 : 10;
        int out = reveal + hold, end = out + OUT_IN + 1;
        Color tone = switch (rarity) {
            case RARE -> Color.fromRGB(46, 198, 226);
            case LEGENDARY -> Color.fromRGB(247, 160, 9);
        };

        List<Entity> all = new ArrayList<>();
        boolean[] done = {false}, announced = {false};
        Runnable finish = () -> {
            if (done[0]) return;
            done[0] = true;
            if (!announced[0]) {
                announced[0] = true;
                announce.run();
            }
            all.forEach(e -> { if (e.isValid()) e.remove(); });
            ACTIVE.remove(player.getUniqueId());
        };
        ACTIVE.put(player.getUniqueId(), finish);

        ItemDisplay rays = display(player, spot, "rays_" + r, all);
        ItemDisplay crystal = preview ? null : display(player, spot, "crystal3d_" + r, all);
        ItemDisplay[] cracks = {null}, card = {null}, portrait = {null}, rays2 = {null};
        TextDisplay[] texts = new TextDisplay[4]; // skin name, hero, rarity, lore (under the card)
        ArmorStand[] stand = {null};
        List<Frag> frags = new ArrayList<>();
        rays.setTransformationMatrix(plane(face, 0, 0, -0.1f, 0, 0).scale(0.01f));
        if (crystal != null) crystal.setTransformationMatrix(crystalM(face, -0.6f, 0, 0, 0.01f));
        sound(player, spot, Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.6f);
        sound(player, spot, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 1.0f);
        float[] shake = {0}, punch = {0}, cardX = {0};

        KillFx.loop(w, tick -> {
            int t = tick + t0;
            if (done[0]) return false;
            if (!player.isOnline() || player.getWorld() != w || player.getLocation().distanceSquared(spot) > 400) {
                finish.run();
                return false;
            }
            if (player.isSneaking() && t > 6 && t < out) { // skip
                finish.run();
                return false;
            }

            // ---- the rays turn the whole time (and swell with the rarity once it's out)
            float raySize = t <= APPEAR ? (float) backOut(t / (double) APPEAR)
                    : t < SHATTER ? 1 + 0.25f * Math.max(0, (t - (SHATTER - 12)) / 12f)
                    : switch (rarity) { case RARE -> 1.3f; case LEGENDARY -> 1.55f; };
            if (t >= out) raySize *= 1 - Math.min(1, (t - out) / (float) OUT_IN);
            place(rays, plane(face, 0, 0, -0.1f, t * 2.5f, 0).scale(raySize * RAYS, raySize * RAYS, 1), 1);
            if (rays2[0] != null) {
                float s2 = raySize * 1.25f;
                place(rays2[0], plane(face, 0, 0, -0.15f, -t * 1.6f + 15, 0).scale(s2 * RAYS, s2 * RAYS, 1), 1);
            }

            // ---- the crystal: up, bobbing; three hits crack it; it trembles, and bursts
            if (t < SHATTER) {
                float grow = t <= APPEAR ? (float) backOut(t / (double) APPEAR) : 1;
                float y = t <= APPEAR ? -0.6f * (1 - grow) : 0.08f * (float) Math.sin((t - APPEAR) * 0.15);
                int hit = (t - HIT1) % HIT_GAP == 0 && t >= HIT1 && t <= HIT1 + HIT_GAP * 2 ? (t - HIT1) / HIT_GAP + 1 : 0;
                if (hit > 0) {
                    if (cracks[0] == null) cracks[0] = display(player, spot, "cracks_" + r + "_1", all);
                    else cracks[0].setItemStack(model("cracks_" + r + "_" + hit));
                    shake[0] = hit % 2 == 0 ? -9 : 9;
                    punch[0] = 0.14f;
                    sound(player, spot, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1.6f, 0.7f + 0.2f * hit);
                    sound(player, spot, Sound.BLOCK_GLASS_HIT, 1.2f, 0.8f + 0.15f * hit);
                    sound(player, spot, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 1.2f);
                    player.spawnParticle(Particle.DUST, at(spot, face, 0, y, 0.2f), 10, 0.25, 0.25, 0.05, 0,
                            new Particle.DustOptions(tone, 1.2f));
                }
                float tremble = t > HIT1 + HIT_GAP * 2 + 4 ? (float) (rnd.nextDouble(-1, 1) * 4 * (t - HIT1 - HIT_GAP * 2) / 14.0) : 0;
                if (t == HIT1 + HIT_GAP * 2 + 6) sound(player, spot, Sound.BLOCK_BEACON_POWER_SELECT, 1.0f, 1.8f);
                float s = grow * (1 + punch[0]);
                float rot = shake[0] + tremble;
                float sway = 22 * (float) Math.sin(t * 0.08); // turns a little so it reads as solid
                place(crystal, crystalM(face, y, rot, sway, s), t <= APPEAR ? 1 : 2);
                if (cracks[0] != null) place(cracks[0], cracksM(face, y, rot, sway, s), 2);
                shake[0] *= 0.55f;
                punch[0] *= 0.6f;
            }

            if (t == SHATTER) {
                if (crystal != null) crystal.remove();
                if (cracks[0] != null) cracks[0].remove();
                for (int i = 0; i < (preview ? 0 : 8); i++) {
                    double a = i * Math.PI / 4 + rnd.nextDouble(-0.3, 0.3);
                    double v = rnd.nextDouble(0.16, 0.28);
                    frags.add(new Frag(display(player, spot, "frag_" + r + "_" + (i % 3), all),
                            (float) (Math.cos(a) * v), (float) (Math.sin(a) * v + 0.05), (float) rnd.nextDouble(0.06, 0.14),
                            (float) rnd.nextDouble(-25, 25)));
                }
                Location c = at(spot, face, 0, 0, 0.2f);
                player.spawnParticle(Particle.END_ROD, c, 24, 0.1, 0.1, 0.1, 0.18);
                player.spawnParticle(Particle.DUST, c, 30, 0.5, 0.5, 0.2, 0, new Particle.DustOptions(tone, 1.6f));
                if (!preview) {
                    sound(player, spot, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.8f, 0.9f);
                    sound(player, spot, Sound.BLOCK_GLASS_BREAK, 1.2f, 1.1f);
                    sound(player, spot, Sound.ENTITY_GENERIC_EXPLODE, 0.35f, 1.8f);
                }
                card[0] = display(player, spot, "card_" + r + (skin.getLore() != null && !shortLore(skin.getLore()) ? "_lore" : ""), all);
                card[0].setTransformationMatrix(cardM(face, 0, -0.2f, 0, 0.2f));
                if (showSkin) {
                    rays2[0] = display(player, spot, "rays_" + r, all);
                    rays2[0].setTransformationMatrix(plane(face, 0, 0, -0.15f, 0, 0).scale(0.01f));
                }
            }

            // ---- shards fly at the camera and fall
            for (Frag f : frags) {
                if (!f.d.isValid()) continue;
                int s = t - SHATTER;
                if (s > 18) {
                    f.d.remove();
                    continue;
                }
                float x = f.vx * s, y = f.vy * s - 0.012f * s * s, z = f.vz * s;
                place(f.d, plane(face, x, y, z, f.spin * s, 0).scale(FRAG, FRAG, 1), 1);
            }

            // ---- the card spins in, slowing, and lands face up
            if (t > SHATTER && t <= reveal && card[0] != null) {
                double k = (t - SHATTER) / (double) spinT;
                float ease = (float) (1 - Math.pow(1 - k, 3));
                float spin = 720 * (1 - ease);
                float size = 0.2f + 0.8f * (float) Math.min(1, backOut(Math.min(1, k * 2.2)));
                place(card[0], cardM(face, 0, -0.2f * (1 - ease), spin, size), 1);
                if (t == SHATTER + 8 || t == SHATTER + 16) sound(player, spot, Sound.ITEM_BOOK_PAGE_TURN, 1.2f, 1.5f);
            }

            // ---- reveal: print the face, the names; then the rarity's flourish
            if (t == reveal) {
                ItemStack head = CosmeticManager.buildArmorEquipment(heroId, skin).get(EquipmentSlot.HEAD);
                if (head == null || head.getType().isAir()) head = new ItemStack(Material.PLAYER_HEAD);
                ItemStack portraitItem = head;
                portrait[0] = w.spawn(spot, ItemDisplay.class, d -> {
                    prep(d);
                    d.setItemStack(portraitItem);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
                });
                show(player, portrait[0], all);
                String skinName = plain(skin.getDisplayName()), heroName = HeroConfig.formatName(heroId);
                texts[0] = text(player, spot, Component.text(skinName, INK, TextDecoration.BOLD), all);
                texts[1] = text(player, spot, Component.text(heroName, INK), all);
                texts[2] = text(player, spot, Component.text(SkinShards.formatRarity(rarity).toUpperCase(java.util.Locale.ROOT),
                        TextColor.color(switch (rarity) {
                            case RARE -> 0x1C88D2;
                            case LEGENDARY -> 0xE07A04;
                        }), TextDecoration.BOLD), all);
                if (skin.getLore() != null) { // printed in the lore card's info box, fitted to it
                    float[] fitL = shortLore(skin.getLore()) ? shortFit(skin.getLore()) : fitLore(skin.getLore());
                    texts[3] = spot.getWorld().spawn(spot, TextDisplay.class, d -> {
                        prep(d);
                        d.text(Component.text(skin.getLore(), LORE_INK, TextDecoration.ITALIC));
                        d.setLineWidth((int) fitL[2]);
                        d.setAlignment(TextDisplay.TextAlignment.CENTER);
                        d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                        d.setShadowed(false);
                        d.setBillboard(Display.Billboard.FIXED);
                    });
                    show(player, texts[3], all);
                    LORE_FIT.put(texts[3], fitL);
                }
                placeFace(face, 0, 0, portrait[0], texts, skinName.length(), heroName.length(), 0);
                placeFace(face, 0, 0, portrait[0], texts, skinName.length(), heroName.length(), 1);
                sound(player, spot, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.2f, 1.2f);
                sound(player, spot, Sound.BLOCK_NOTE_BLOCK_CHIME, 1.2f, 1.6f);
                switch (rarity) {
                    case RARE -> sound(player, spot, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
                    case LEGENDARY -> {
                        sound(player, spot, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
                        sound(player, spot, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1.2f, 1.0f);
                    }
                }
                announced[0] = true;
                announce.run();
            }
            if (t >= reveal && t < reveal + (rarity == Rarity.LEGENDARY ? 30 : 16) && t % 2 == 0) {
                Location c = at(spot, face, (float) rnd.nextDouble(-1.6, 1.6), 1.6f, 0.4f);
                player.spawnParticle(Particle.DUST, c, 6, 0.3, 0.1, 0.2, 0, new Particle.DustOptions(rnd.nextBoolean() ? tone : Color.WHITE, 1.0f));
                if (rarity == Rarity.LEGENDARY) player.spawnParticle(Particle.FIREWORK, c, 2, 0.4, 0.2, 0.2, 0.02);
            }

            // ---- legendary: the card steps aside and the skin itself rises up beside it
            int step = reveal + lift;
            if (showSkin && t > step && t <= step + 8) {
                double k = (t - step) / 8.0;
                cardX[0] = (float) (-0.95 * (1 - Math.pow(1 - k, 3)));
                place(card[0], cardM(face, cardX[0], 0, 0, 1), 1);
                placeFace(face, cardX[0], 0, portrait[0], texts, 0, 0, 1);
            }
            if (showSkin && t == step + rise) {
                Location feet = at(spot, face, 1.05f, -3.2f, 0.25f);
                feet.setYaw(face);
                stand[0] = w.spawn(feet, ArmorStand.class, a -> {
                    KillFx.tag(a);
                    a.setVisibleByDefault(false);
                    a.setGravity(false);
                    a.setInvulnerable(true);
                    a.setArms(true);
                    a.setBasePlate(false);
                    a.setCanPickupItems(false);
                    a.setDisabledSlots(EquipmentSlot.values());
                    CosmeticManager.buildArmorEquipment(heroId, skin).forEach((slot, item) -> a.getEquipment().setItem(slot, item));
                    a.getEquipment().setItemInMainHand(CosmeticManager.buildPrimaryItem(heroId, skin));
                    me.stolyy.heroes.vfx.cosmetic.SkinPoses.apply(a, heroId, skin.getId()); // its gallery statue's pose
                });
                show(player, stand[0], all);
                sound(player, spot, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.4f, 0.6f);
            }
            if (stand[0] != null && stand[0].isValid() && t > step + rise && t <= step + rise + riseT) {
                double k = (t - step - rise) / (double) riseT;
                Location feet = at(spot, face, 1.05f, -3.2f + 1.75f * (float) backOut(k), 0.25f);
                feet.setYaw(face);
                stand[0].teleport(feet);
                if (t % 2 == 0) player.spawnParticle(Particle.BLOCK, at(spot, face, 1.05f, -1.4f, 0.25f), 6, 0.3, 0.05, 0.3, 0,
                        feet.clone().add(0, -0.1, 0).getBlock().getBlockData().getMaterial().isAir()
                                ? Material.DIRT.createBlockData() : feet.clone().add(0, -0.1, 0).getBlock().getBlockData());
                if (t == step + rise + riseT) { // ta-da
                    sound(player, spot, Sound.ITEM_TOTEM_USE, 0.5f, 1.3f);
                    player.spawnParticle(Particle.TOTEM_OF_UNDYING, at(spot, face, 1.05f, 0.4f, 0.25f), 40, 0.3, 0.6, 0.3, 0.25);
                }
            }

            // ---- and away
            if (t >= out && t < out + OUT_IN) {
                double k = (t - out + 1) / (double) OUT_IN;
                float s = (float) Math.max(0.01, 1 - k * k);
                if (card[0] != null) place(card[0], cardM(face, cardX[0], 0, 0, s), 1);
                placeFace(face, cardX[0], 0, portrait[0], texts, 0, 0, 1, s);
                if (stand[0] != null && stand[0].isValid()) {
                    Location feet = at(spot, face, 1.05f, -1.45f - 2.2f * (float) (k * k), 0.25f);
                    feet.setYaw(face);
                    stand[0].teleport(feet);
                }
                if (t == out) sound(player, spot, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1.0f, 1.4f);
            }
            if (t >= end) {
                finish.run();
                return false;
            }
            return true;
        }, finish);
    }

    /** Clears every pull in progress (plugin disable). */
    public static void stopAll() {
        new ArrayList<>(ACTIVE.values()).forEach(Runnable::run);
    }

    private record Frag(ItemDisplay d, float vx, float vy, float vz, float spin) {}

    // ------------------------------------------------------------------ where things are (+Z toward the viewer)

    private static Matrix4f local(float face) {
        return new Matrix4f().rotateY((float) Math.toRadians(-face));
    }

    /** A plane at (x, y, z), turned {@code rotZ} in its own plane and {@code rotY} about its upright; scale after. */
    private static Matrix4f plane(float face, float x, float y, float z, float rotZ, float rotY) {
        return local(face).translate(x, y, z).rotateY((float) Math.toRadians(rotY)).rotateZ((float) Math.toRadians(rotZ))
                .rotateY((float) Math.PI);
    }

    /**
     * The 3D Smash crystal (Hero4Pack {@code shardpull_crystal3d_*}, the voxel {@code smash_crystal} model: one cube a
     * pixel of its 32 px texture, 2 blocks tall at scale 1, sitting half a block high and its front face 4 px forward).
     */
    private static Matrix4f crystalM(float face, float y, float rotZ, float rotY, float grow) {
        float s = MODEL * grow;
        return local(face).translate(0, y, 0).rotateY((float) Math.toRadians(rotY)).rotateZ((float) Math.toRadians(rotZ))
                .scale(s).rotateY((float) Math.PI).translate(0, -0.5f, 0);
    }

    /** The crack overlay, laid on the crystal's front face pixel for pixel (it's drawn on the same 32 px grid). */
    private static Matrix4f cracksM(float face, float y, float rotZ, float rotY, float grow) {
        float s = MODEL * grow;
        return local(face).translate(0, y, 0).rotateY((float) Math.toRadians(rotY)).rotateZ((float) Math.toRadians(rotZ))
                .translate(0, 0, 0.25f * s + 0.012f).scale(2 * s, 2 * s, 1).rotateY((float) Math.PI);
    }

    private static Matrix4f cardM(float face, float x, float z, float spin, float size) {
        return plane(face, x, 0, z, 0, spin).scale(CARD * size, CARD * size, 1);
    }

    private static void placeFace(float face, float x, float z, ItemDisplay portrait, TextDisplay[] texts,
                                  int skinLen, int heroLen, int ticks) {
        placeFace(face, x, z, portrait, texts, skinLen, heroLen, ticks, 1);
    }

    private static final Map<TextDisplay, Float> TEXT_SIZE = new java.util.WeakHashMap<>();
    /** Per lore display: {scale, lines, line width in font px}. */
    private static final Map<TextDisplay, float[]> LORE_FIT = new java.util.WeakHashMap<>();
    private static final TextColor LORE_INK = TextColor.color(92, 70, 48);
    /** The lore card's layout (textures/item/shardpull/shardpull_card_*_lore; card px from its top, +4 on the 64 px
     *  canvas these Ys use): art window 11-23, info box 25-51 with a rule at 33, no stars. Lore fills 34.5-50.5. */
    private static final float LORE_ART_Y = (32 - 22) * CARD / 64, LORE_HERO_Y = (32 - 31.6f) * CARD / 64,
            LORE_RARITY_Y = (32 - 34.8f) * CARD / 64, LORE_MID_Y = (32 - 46.6f) * CARD / 64,
            LORE_W = 29.5f * PX, LORE_H = 15f * PX, LORE_PORTRAIT = 0.3f; // ~10 px head in the 11 px window

    /** Font advance (px) of a character in Minecraft's default font, near enough to predict wrapping. */
    private static int glyph(char c) {
        return switch (c) {
            case 'i', '!', '.', ',', ':', ';', '|', '\'' -> 2;
            case 'l', '`' -> 3;
            case ' ', 't', 'I', '[', ']', '(', ')', '"', '*' -> 4;
            case 'f', 'k', '<', '>', '{', '}' -> 5;
            default -> 6;
        };
    }

    /** Lines {@code s} word-wraps to at {@code width} font px. */
    private static int wrapLines(String s, int width) {
        int lines = 1, col = 0, space = glyph(' ');
        for (String word : s.split("\\s+")) {
            int w = 0;
            for (char c : word.toCharArray()) w += glyph(c);
            if (col > 0 && col + space + w > width) { lines++; col = w; } else col += (col > 0 ? space : 0) + w;
        }
        return lines;
    }

    /** A one-liner ("Nobody crosses the Pug.") fits the regular card: one line between the rarity and the stars. */
    private static final float SHORT_SCALE = 0.34f, SHORT_HERO_Y = (32 - 41.6f) * CARD / 64,
            SHORT_RARITY_Y = (32 - 45.2f) * CARD / 64, SHORT_MID_Y = (32 - 48.7f) * CARD / 64;

    private static boolean shortLore(String lore) {
        return wrapLines(lore, (int) (LORE_W * 40 / SHORT_SCALE)) <= 1;
    }

    /** {scale, lines, width, 1 = short (regular card)}. */
    private static float[] shortFit(String lore) {
        return new float[]{SHORT_SCALE, 1, (int) (LORE_W * 40 / SHORT_SCALE), 1};
    }

    /** The largest text scale (and its line count / width) at which {@code lore} fits the lore box. */
    private static float[] fitLore(String lore) {
        for (float s = 0.5f; s > 0.12f; s -= 0.01f) {
            int width = (int) (LORE_W * 40 / s);
            int lines = wrapLines(lore, width);
            if (lines * LINE * s <= LORE_H) return new float[]{s, lines, width};
        }
        int width = (int) (LORE_W * 40 / 0.12f);
        return new float[]{0.12f, wrapLines(lore, width), width};
    }

    /** The portrait and lines printed on the card; text sizes are fitted once (when the lengths are given). */
    private static void placeFace(float face, float x, float z, ItemDisplay portrait, TextDisplay[] texts,
                                  int skinLen, int heroLen, int ticks, float size) {
        if (skinLen > 0 && texts[0] != null) TEXT_SIZE.put(texts[0], fit(skinLen, 0.72f));
        if (heroLen > 0 && texts[1] != null) TEXT_SIZE.put(texts[1], fit(heroLen, 0.6f));
        float[] lf = texts.length > 3 && texts[3] != null ? LORE_FIT.get(texts[3]) : null;
        boolean shortQ = lf != null && lf.length > 3 && lf[3] == 1;   // one-liner on the regular card
        boolean lore = lf != null && !shortQ;                        // the lore card layout
        if (texts[2] != null) TEXT_SIZE.putIfAbsent(texts[2], lore ? 0.42f : shortQ ? 0.5f : 0.55f);
        if (lore && heroLen > 0 && texts[1] != null) TEXT_SIZE.put(texts[1], fit(heroLen, 0.5f));
        if (shortQ && heroLen > 0 && texts[1] != null) TEXT_SIZE.put(texts[1], fit(heroLen, 0.55f));
        Matrix4f base = local(face).translate(x, 0, z).scale(size);
        if (portrait != null) {
            float s = lore ? LORE_PORTRAIT : PORTRAIT;
            place(portrait, new Matrix4f(base).translate(0, lore ? LORE_ART_Y : ART_Y, FRONT + 0.03f).scale(s, s, s * 0.12f), ticks);
        }
        if (lf != null) { // printed in the info box, centred on its lore area (a one-liner: above the stars)
            float[] f = lf;
            float y = (shortQ ? SHORT_MID_Y : LORE_MID_Y) - f[1] * LINE * f[0] / 2;
            place(texts[3], new Matrix4f(base).translate(0, y, FRONT).scale(f[0]), ticks);
        }
        float[] ys = lore ? new float[]{NAME_Y, LORE_HERO_Y, LORE_RARITY_Y}
                : shortQ ? new float[]{NAME_Y, SHORT_HERO_Y, SHORT_RARITY_Y} : new float[]{NAME_Y, HERO_Y, RARITY_Y};
        for (int i = 0; i < 3; i++) {
            if (texts[i] == null) continue;
            float ts = TEXT_SIZE.getOrDefault(texts[i], 0.6f);
            place(texts[i], new Matrix4f(base).translate(0, ys[i] - ts * LINE / 2, FRONT).scale(ts), ticks);
        }
    }

    /** Text scale so {@code len} characters fit across the card's 1.7-block-wide bars. */
    private static float fit(int len, float max) {
        return Math.min(max, 1.6f / (Math.max(1, len) * 0.15f));
    }

    private static Location at(Location spot, float face, float x, float y, float z) {
        Vector3f p = local(face).transformPosition(new Vector3f(x, y, z));
        return spot.clone().add(p.x, p.y, p.z);
    }

    private static double backOut(double k) {
        double c = 1.6, x = k - 1;
        return 1 + (c + 1) * x * x * x + c * x * x;
    }

    // ------------------------------------------------------------------ spawning (only the opener sees any of it)

    private static ItemStack model(String name) {
        ItemStack it = new ItemStack(Material.STICK);
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                net.kyori.adventure.key.Key.key("minecraft", "shardpull_" + name));
        return it;
    }

    private static void prep(Display d) {
        KillFx.tag(d);
        d.setVisibleByDefault(false);
        d.setViewRange(2f);
        d.setBrightness(new Display.Brightness(15, 15));
    }

    private static void show(Player player, Entity e, List<Entity> all) {
        player.showEntity(Heroes.getInstance(), e);
        all.add(e);
    }

    private static ItemDisplay display(Player player, Location spot, String name, List<Entity> all) {
        ItemDisplay d = spot.getWorld().spawn(spot, ItemDisplay.class, e -> {
            prep(e);
            e.setItemStack(model(name));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        });
        show(player, d, all);
        return d;
    }

    private static TextDisplay text(Player player, Location spot, Component c, List<Entity> all) {
        TextDisplay d = spot.getWorld().spawn(spot, TextDisplay.class, e -> {
            prep(e);
            e.text(c);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(false);
            e.setBillboard(Display.Billboard.FIXED);
        });
        show(player, d, all);
        return d;
    }

    private static void place(Display d, Matrix4f m, int ticks) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformationMatrix(m);
    }

    private static void sound(Player player, Location at, Sound s, float volume, float pitch) {
        player.playSound(at, s, volume, pitch);
    }

    private static String plain(String s) {
        return s.replaceAll("<[^>]*>", "").replaceAll("[&§][0-9a-fk-orA-FK-OR]", "");
    }
}
