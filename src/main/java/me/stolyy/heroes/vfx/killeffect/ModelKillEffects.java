package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * The animated-model kill effects. Each plays a ModelEngine model (converted for {@link BbAnimation}: {@code killeffects/<id>.json} + the
 * Hero4Pack item models), its sound ({@code killeffect.<sound>}) and its particles, on its timing.
 *
 * <p>Their models carry a grey stand-in body that ModelEngine re-skins as the victim. We can't do that, so where the
 * effect has one it's left out of the conversion and the victim's own body (an armor stand in their hero gear) does
 * what it did - leans back and rises, sinks, swells and pops, loses limbs. Jade Crystallize is a statue of its own, so the body just
 * gives way to the statue.
 */
final class ModelKillEffects {
    private ModelKillEffects() {}

    /** Per tick: the particles, and what the body does (return false when the body's gone). */
    interface Fx { void at(World w, Location feet, int tick); }

    /** The model playing for the effect whose particles are being drawn right now (all on the main thread). */
    private static BbAnimation.Playback model;

    private interface BodyAct { boolean at(ArmorStand body, Location feet, int tick); }

    static List<KillEffects.KillEffect> all() {
        return List.of(
                new Ec("bubblybubble", "Bubbly Bubble", "bubble", ModelKillEffects::bubbly, ModelKillEffects::limbByLimb),
                new Ec("disintegration", "Disintegration", "digital_disintegration", ModelKillEffects::digital, (b, f, t) -> shrinkOut(b, t, 17, 20)),
                new Ec("ashestoashes", "Goodbye", "dissolve_into_ash", ModelKillEffects::ash, ModelKillEffects::sink),
                new Ec("featherscatter", "Feather Scatter", "feather_scatter", ModelKillEffects::feathers, ModelKillEffects::swellPop),
                // ---- Volume 1 (1.16+ "vanilla" set)
                new Ec("arcadegameover", "Arcade Game Over", "arcade_gameover", ModelKillEffects::none,
                        new Track(new double[]{0, .5, .9, 1.05}, new double[]{0, -2, 6, -10.5}, 24).spin(10, 18, 167)),
                new Ec("knockoutko", "KO", "knockout_ko", ModelKillEffects::knockout,
                        new Track(new double[]{0, .15, .3}, new double[]{0, 5, 6.4}, 27).flat(6)),
                new Ec("plantfoodfeasting", "Plant Food Feasting", "plantfood_feasting", ModelKillEffects::none,
                        new Track(new double[]{0, .5}, new double[]{0, -4}, 17)),
                new Ec("quicksand", "Quicksand", "quicksand", ModelKillEffects::quicksand,
                        new Track(new double[]{0, .3, .6, 1.0, 1.4}, new double[]{0, -4, -11.2, -22.2, -30.2}, 37).legs(14)),
                new Ec("sharkattack", "Shark Attack", "shark_attack", ModelKillEffects::none,
                        new Track(new double[]{0, .2, .3, .4, .75, .9, 1.0, 1.3, 1.45}, new double[]{0, 4.5, 2.9, 7.9, 2.9, -8.6, 7.9, 2.9, -8.6}, 31).hide(7, "legs", "feet", "stand").hide(18, "arms", "hand", "chest")),
                new Ec("tentaclegrasp", "Tentacle Grasp", "tentacle_grasp", ModelKillEffects::none,
                        new Track(new double[]{0, .95, 1.65, 1.9, 2.2, 2.4, 2.5}, new double[]{0, 2.3, 6.3, 15.2, 11.6, -34.8, -68.8}, 50).spin(19, 44, 87)),
                // ---- Vanilla Volume 5
                new Ec("constellation", "Constellation", "constellation", ModelKillEffects::constellation,
                        new Track(new double[]{0, .35, .5}, new double[]{0, -4, 0}, 11)),
                // fog: blown up so the clouds swallow them whole; they're gone by the time it drifts off (1.5s on)
                new Ec("fogenvelop", "Fog Envelop", "fog_envelop", ModelKillEffects::none, new Track(new double[]{0}, new double[]{0}, 30), 1.9f),
                new Ec("jadecrystallize", "Jade Crystallize", "jade_crystallize", ModelKillEffects::jade, ModelKillEffects::statue),
                new Ec("northstarrecalls", "Lights Out", "northstar_recalls", ModelKillEffects::northstar, new Track(new double[]{0}, new double[]{0}, 4)),
                new Ec("prismaticlight", "Prismatic Light", "prismatic_light", ModelKillEffects::none,
                        new Track(new double[]{0, .25, .5}, new double[]{-1, 2, -9}, 10).spin(0, 10, 360)),
                new Ec("quillink", "Quill Ink", "quill_ink", ModelKillEffects::quill,
                        new Track(new double[]{0}, new double[]{0}, 28).hide(13, "legs", "feet", "stand").hide(20, "arms", "hand", "chest")),
                // ---- Halloween set (their logout animations)
                // Mr Monster's Monster Door: the hell gate's hand and drag (Decimation still uses the gate), through his door
                new Ec("monsterdoor", "Monster Door", "hellgate", ModelKillEffects::none,
                        new Track(new double[]{0, .3, .85, 1, 1.3, 1.65, 2}, new double[]{0, .6, .6, 2.4, 2.4, 2.4, 2.4}, 40)
                                .along(0, 0, 0, 4, 11, 25, 39.3).pose(6, KillFx::reach))
                        .model("hellgate", "door", "ef_material").prop(RosterKillEffects.MonsterDoorProp::new, RosterKillEffects.MonsterDoorProp.TICKS)
                        .delay(RosterKillEffects.MonsterDoorProp.OPENED), // the door's open before the hand comes out
                // the Midnight Lord swoops down, grabs them, and they burst into bats
                new Ec("midnightlord", "Midnight Lord", "midnightlord", ModelKillEffects::midnight,
                        new Track(new double[]{0, .45, .6, .8, 1, 1.2, 1.5, 1.6, 1.65}, new double[]{0, 0, 6, 6, 0, 0, 2, 31, 40}, 33)
                                .pose(12, KillFx::reach)),
                // ---- Intros set: their join animations played backwards, so they leave instead of arrive
                // wings unfold and they're lifted up into the light
                new Ec("ascendant", "Ascendant", "ascendant", ModelKillEffects::ascendant,
                        new Track(new double[]{0, .3, .65, 1, 1.2, 1.6, 1.85, 2.3, 2.7}, new double[]{0, 0, 0, -2.3, .5, 38.5, 34.5, 45, 59}, 54)
                                .along(0, 0, -1, 3, 8, 0, 0, 0, 0).pose(20, KillFx::reach)),
                // a candle-lit summoning circle opens; they're taken in a puff of smoke
                new Ec("cultistritual", "Cultist Ritual", "cultistritual", ModelKillEffects::ritual,
                        new Track(new double[]{0, .25, .5, .75, .9, 1.2, 1.3}, new double[]{0, 0, -5.1, -5.1, 9.9, 2.9, -4}, 26)),
                // played forwards: a meteor crashes down on them, and they blow apart in the blast and crater
                new Ec("solarember", "Solar Ember", "solarember", ModelKillEffects::ember, ModelKillEffects::meteorHit),
                // a vine rises in front of them; its curled pink leaf slides in under their feet, scoops them up and
                // flings them over into the flower's mouth (path = the leaf tip's, sampled from the model)
                new Ec("springbloom", "Spring Bloom", "springbloom", ModelKillEffects::bloom,
                        new Track(new double[]{0, 2.4, 2.45, 2.5, 2.55, 2.6, 2.65, 2.7, 2.75, 2.8, 2.85, 3, 3.25, 3.5, 3.7, 3.85},
                                new double[]{0, 0, 1, 10, 24, 40, 56, 68, 76, 80, 80, 62, 42, 33, 17, -5}, 77)
                                .along(0, 0, 2, 1, 1, 3, 9, 20, 32, 45, 56, 66, 67, 51, 36, 36)
                                .side(0, 0, -4, -5, -5, -6, -8, -10, -11, -10, -9, -6, 3, 8, 0, 0)
                                .pose(8, KillFx::reach).smooth()),
                new Decimation(),
                new SpiderVersePortal(),
                new ComicPanel(),
                new ShatteredIce());
    }

    /**
     * Shattered Ice: frost spreads over the ground under them and a block of ice grows up from their feet, freezing them
     * mid-flinch. It cracks in three stages, shuddering each time - then bursts into real tumbling chunks of ice that
     * bounce away across the frost, their hero's head flying off with them, and it all melts away.
     */
    private static final class ShatteredIce implements KillEffects.KillEffect {
        private static final int FROST_IN = 8, GROW_FROM = 3, GROW_IN = 14, SHATTER = 44, END = 76;
        private static final int[] CRACKS = {22, 30, 37};
        /** The ice block (blocks) and the frost patch's size. */
        private static final float SX = 1.15f, SY = 2.3f, SZ = 1.15f, FROST = 2.8f;
        private static final int CHUNKS = 16;
        private static final org.bukkit.block.data.BlockData ICE = Material.ICE.createBlockData();

        /** One flying chunk: where it is (relative to their feet), how it's moving and spinning, and its shape. */
        private static final class Chunk {
            org.bukkit.entity.ItemDisplay d;
            Vector pos, vel;
            org.joml.Vector3f axis;
            float angle, spin, sx, sy, sz;
        }

        @Override
        public String id() {
            return "shatteredice";
        }

        @Override
        public String displayName() {
            return "Shattered Ice";
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(stand, at, velocity, 60, this::run);
        }

        private static org.bukkit.inventory.ItemStack item(String model) {
            org.bukkit.inventory.ItemStack item = new org.bukkit.inventory.ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                    net.kyori.adventure.key.Key.key("minecraft", "killeffect_shatteredice_" + model));
            return item;
        }

        private static org.bukkit.entity.ItemDisplay display(World w, Location spot, String model, int light) {
            org.bukkit.inventory.ItemStack item = item(model);
            return w.spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                d.setBrightness(new org.bukkit.entity.Display.Brightness(light, 15));
                d.setViewRange(2f);
                d.setTransformationMatrix(new org.joml.Matrix4f().scale(0.001f));
            });
        }

        private static void place(org.bukkit.entity.ItemDisplay d, org.joml.Matrix4f m) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            d.setTransformationMatrix(m);
        }

        private void run(ArmorStand b) {
            World w = b.getWorld();
            Location feet = b.getLocation();
            b.setGravity(false);
            float a = (float) Math.toRadians(feet.getYaw());
            Location spot = feet.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            org.bukkit.entity.ItemDisplay frost = display(w, spot.clone().add(0, 0.03, 0), "frost", 12);
            org.bukkit.entity.ItemDisplay ice = display(w, spot, "0", 12);
            java.util.List<Chunk> chunks = new java.util.ArrayList<>();
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            boolean[] gone = {false};
            w.playSound(feet, Sound.BLOCK_POWDER_SNOW_PLACE, 2f, 0.7f);
            w.playSound(feet, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.5f, 0.8f);

            KillFx.loop(t -> {
                if (!frost.isValid()) {
                    ice.remove();
                    for (Chunk c : chunks) c.d.remove();
                    return false;
                }
                // ---- the frost patch: spreads out, then melts away at the end
                if (t <= FROST_IN || t >= END - 10) {
                    double k = t <= FROST_IN ? t / (double) FROST_IN : (END - t) / 10.0;
                    float s = FROST * (float) Math.max(0.001, 1 - Math.pow(1 - Math.max(0, k), 2));
                    place(frost, new org.joml.Matrix4f().rotateY(-a).scale(s, 1, s));
                }
                if (t < GROW_IN) w.spawnParticle(Particle.SNOWFLAKE, feet.clone().add(0, 0.2 + t * 0.12, 0), 3, 0.5, 0.2, 0.5, 0.01);

                // ---- the ice block: grows up from their feet, cracks, shudders
                if (t < SHATTER) {
                    float k = t < GROW_FROM ? 0 : (float) Math.min(1, (t - GROW_FROM) / (double) (GROW_IN - GROW_FROM));
                    k = 1 - (1 - k) * (1 - k);
                    float jx = 0, jz = 0;
                    for (int i = 0; i < CRACKS.length; i++) {
                        int since = t - CRACKS[i];
                        if (since == 0) {
                            ice.setItemStack(item(String.valueOf(i + 1)));
                            w.playSound(feet, Sound.BLOCK_LARGE_AMETHYST_BUD_BREAK, 2f, 0.6f + i * 0.15f);
                            w.playSound(feet, Sound.ENTITY_TURTLE_EGG_CRACK, 2f, 0.6f);
                            w.playSound(feet, Sound.BLOCK_GLASS_HIT, 2f, 0.6f);
                            w.spawnParticle(Particle.BLOCK, feet.clone().add(0, 1.2, 0), 8 + 6 * i, 0.5, 0.9, 0.5, 0, ICE);
                        }
                        if (since >= 0 && since < 3) { // shudder
                            float j = 0.05f * (i + 1) * (1 - since / 3f);
                            jx = (float) r.nextDouble(-j, j);
                            jz = (float) r.nextDouble(-j, j);
                        }
                    }
                    boolean still = t > GROW_IN + 1 && jx == 0 && !java.util.Arrays.stream(CRACKS).anyMatch(c -> t - c == 3);
                    if (!still) place(ice, new org.joml.Matrix4f().translate(jx, SY * k / 2, jz).rotateY(-a).scale(SX, Math.max(0.001f, SY * k), SZ));
                    if (t == GROW_IN) {
                        w.playSound(feet, Sound.BLOCK_GLASS_PLACE, 2f, 0.6f);
                        w.playSound(feet, Sound.BLOCK_POWDER_SNOW_BREAK, 2f, 0.6f);
                    }
                }

                // ---- them: flinch as the cold hits, shiver while it climbs, then frozen solid
                if (!gone[0]) {
                    if (!b.isValid()) {
                        gone[0] = true;
                    } else if (t == GROW_FROM) {
                        b.setHeadPose(new EulerAngle(Math.toRadians(20), Math.toRadians(-15), 0));
                        b.setBodyPose(new EulerAngle(Math.toRadians(6), 0, 0));
                        b.setRightArmPose(new EulerAngle(Math.toRadians(-105), Math.toRadians(-20), Math.toRadians(25)));
                        b.setLeftArmPose(new EulerAngle(Math.toRadians(-95), Math.toRadians(25), Math.toRadians(-30)));
                        b.setRightLegPose(new EulerAngle(Math.toRadians(-8), 0, Math.toRadians(4)));
                        b.setLeftLegPose(new EulerAngle(Math.toRadians(8), 0, Math.toRadians(-4)));
                    } else if (t > GROW_FROM && t < GROW_IN) {
                        double j = 0.03;
                        b.teleport(feet.clone().add(r.nextDouble(-j, j), 0, r.nextDouble(-j, j)));
                    } else if (t == GROW_IN) {
                        b.teleport(feet);
                    }
                }

                // ---- SHATTER
                if (t == SHATTER) {
                    ice.remove();
                    Location mid = feet.clone().add(0, 1.1, 0);
                    if (!gone[0] && b.isValid()) {
                        EntityEquipment eq = b.getEquipment();
                        org.bukkit.inventory.ItemStack head = eq != null ? eq.getHelmet() : null;
                        b.remove();
                        gone[0] = true;
                        double ha = r.nextDouble(Math.PI * 2);
                        KillFx.looseHead(feet.clone().add(0, 1.6, 0), head, new Vector(Math.cos(ha) * 0.25, 0.6, Math.sin(ha) * 0.25), 40);
                    }
                    for (int i = 0; i < CHUNKS; i++) {
                        Chunk c = new Chunk();
                        c.pos = new Vector(r.nextDouble(-0.45, 0.45), r.nextDouble(0.2, 2.1), r.nextDouble(-0.45, 0.45));
                        Vector out = new Vector(c.pos.getX(), 0, c.pos.getZ());
                        if (out.lengthSquared() < 1e-4) out = new Vector(r.nextDouble(-1, 1), 0, r.nextDouble(-1, 1));
                        out.normalize().multiply(r.nextDouble(0.18, 0.42));
                        c.vel = out.setY(r.nextDouble(0.15, 0.45));
                        c.axis = new org.joml.Vector3f((float) r.nextDouble(-1, 1), (float) r.nextDouble(-1, 1), (float) r.nextDouble(-1, 1)).normalize();
                        c.angle = (float) r.nextDouble(Math.PI * 2);
                        c.spin = (float) r.nextDouble(0.25, 0.6) * (r.nextBoolean() ? 1 : -1);
                        float base = (float) r.nextDouble(0.45, 0.95);
                        c.sx = base * (float) r.nextDouble(0.7, 1.3);
                        c.sy = base * (float) r.nextDouble(0.7, 1.3);
                        c.sz = base * (float) r.nextDouble(0.7, 1.3);
                        c.d = display(w, spot, "chunk", 12);
                        chunks.add(c);
                    }
                    w.spawnParticle(Particle.BLOCK, mid, 45, 0.5, 0.9, 0.5, 0, ICE);
                    w.spawnParticle(Particle.SNOWFLAKE, mid, 20, 0.5, 0.8, 0.5, 0.08);
                    w.playSound(feet, Sound.BLOCK_GLASS_BREAK, 2.5f, 0.6f);
                    w.playSound(feet, Sound.BLOCK_GLASS_BREAK, 2.5f, 0.9f);
                    w.playSound(feet, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 2f, 0.6f);
                    w.playSound(feet, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.6f);
                }

                // ---- the chunks: tumbling, falling, bouncing along the frost, then melting away
                for (Chunk c : chunks) {
                    double half = 0.25 * Math.max(c.sx, Math.max(c.sy, c.sz));
                    c.vel.setY(c.vel.getY() - 0.06);
                    c.pos.add(c.vel);
                    if (c.pos.getY() < half) { // hit the ground
                        c.pos.setY(half);
                        if (c.vel.getY() < -0.08) {
                            c.vel.setY(-c.vel.getY() * 0.35);
                            c.spin *= 0.6f;
                        } else {
                            c.vel.setY(0);
                        }
                        c.vel.setX(c.vel.getX() * 0.6);
                        c.vel.setZ(c.vel.getZ() * 0.6);
                    }
                    c.angle += c.spin;
                    float melt = (float) Math.min(1, (END - t) / 8.0);
                    place(c.d, new org.joml.Matrix4f()
                            .translate((float) c.pos.getX(), (float) c.pos.getY(), (float) c.pos.getZ())
                            .rotate(c.angle, c.axis)
                            .scale(Math.max(0.001f, c.sx * melt), Math.max(0.001f, c.sy * melt), Math.max(0.001f, c.sz * melt)));
                }

                if (t >= END) {
                    frost.remove();
                    ice.remove();
                    for (Chunk c : chunks) c.d.remove();
                    if (!gone[0] && b.isValid()) b.remove();
                    return false;
                }
                return true;
            });
        }
    }

    /**
     * Comic Panel: the hit freezes into a comic panel built round them in real depth - a halftone sunburst slams up
     * behind them, a thick black 3D panel frame lands in front, and a KAPOW! bursts out over them with its drop
     * shadow. Then the page rips down the middle: both halves (paper and frame) tumble apart and they're gone in a
     * splash of ink.
     */
    private static final class ComicPanel implements KillEffects.KillEffect {
        private static final int BACK_IN = 5, FRAME_FROM = 3, FRAME_IN = 7, KAPOW_FROM = 9, KAPOW_IN = 13, TEAR = 34, FALL = 11, END = 60;
        /** The panel (blocks; 48x56 px of art at 1/20 block), its centre's height, and where its layers sit front-to-back. */
        private static final float W = 2.4f, H = 2.8f, CENTRE_Y = 1.4f, BACK_Z = -0.6f, FRAME_Z = 0.45f;
        /** The KAPOW! (96x56 px), where it sits on the panel, its tilt, and its shadow's offset. */
        private static final float KW = 2.5f, KH = 1.46f, KX = 0.55f, KY = 1.0f, KZ = 0.85f, K_TILT = -10f;
        private static final Particle.DustOptions INK = new Particle.DustOptions(Color.fromRGB(18, 16, 24), 2.0f);
        private static final Particle.DustOptions PAPER = new Particle.DustOptions(Color.fromRGB(250, 246, 232), 1.4f);

        @Override
        public String id() {
            return "comicpanel";
        }

        @Override
        public String displayName() {
            return "Comic Panel";
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            // the panel's printed for whoever got the kill - it faces them; else the way the body faces (a preview's
            // body faces the one previewing, and a victim's usually faced whoever hit them)
            org.bukkit.entity.Player viewer = victim.getKiller();
            float faceYaw = at.getYaw();
            if (viewer != null) {
                Vector to = viewer.getLocation().toVector().subtract(at.toVector());
                if (to.getX() * to.getX() + to.getZ() * to.getZ() > 0.01) faceYaw = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
            }
            float face = faceYaw;
            KillFx.afterLanding(stand, at, velocity, 60, st -> run(st, face));
        }

        private static org.bukkit.entity.ItemDisplay layer(World w, Location spot, String model) {
            org.bukkit.inventory.ItemStack item = new org.bukkit.inventory.ItemStack(Material.STICK);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                    net.kyori.adventure.key.Key.key("minecraft", "killeffect_comicpanel_" + model));
            return w.spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setItemStack(item);
                d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                d.setViewRange(2f);
                d.setTransformationMatrix(new org.joml.Matrix4f().scale(0.001f));
            });
        }

        private static void place(org.bukkit.entity.ItemDisplay d, org.joml.Matrix4f m) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(1);
            // item displays turn their model 180 degrees on the spot after our transform: turn it back, so each half's
            // art is really on its own side (else the left half draws on the right and topples the wrong way, up
            // over the top) and the art's front faces the reader
            d.setTransformationMatrix(new org.joml.Matrix4f(m).rotateY((float) Math.PI));
        }

        /** Springs from 0 up past 1 and settles (k 0..1). */
        private static float pop(double k) {
            k = Math.max(0, Math.min(1, k));
            return (float) Math.max(0.001, 1 + 2.4 * Math.pow(k - 1, 3) + 1.4 * Math.pow(k - 1, 2));
        }

        private void run(ArmorStand b, float faceYaw) {
            World w = b.getWorld();
            Location feet = b.getLocation();
            feet.setYaw(faceYaw); // they turn to face the reader too
            feet.setPitch(0);
            b.setGravity(false);
            float a = (float) Math.toRadians(faceYaw);
            Location spot = feet.clone().add(0, CENTRE_Y, 0);
            spot.setYaw(0);
            spot.setPitch(0);
            // [0] left, [1] right
            org.bukkit.entity.ItemDisplay[] back = {layer(w, spot, "back_l"), layer(w, spot, "back_r")};
            org.bukkit.entity.ItemDisplay[] frame = {layer(w, spot, "frame_l"), layer(w, spot, "frame_r")};
            org.bukkit.entity.ItemDisplay shadow = layer(w, spot, "kapow_shadow");
            org.bukkit.entity.ItemDisplay kapow = layer(w, spot, "kapow");
            java.util.List<org.bukkit.entity.ItemDisplay> all = java.util.List.of(back[0], back[1], frame[0], frame[1], shadow, kapow);

            // frozen mid-hit: knocked back, arms flung
            b.teleport(feet.clone().add(0, 0.12, 0));
            b.setHeadPose(new EulerAngle(Math.toRadians(-30), Math.toRadians(15), 0));
            b.setBodyPose(new EulerAngle(Math.toRadians(-14), 0, Math.toRadians(6)));
            b.setRightArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(40)));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(-110), 0, Math.toRadians(-60)));
            b.setRightLegPose(new EulerAngle(Math.toRadians(-25), 0, Math.toRadians(8)));
            b.setLeftLegPose(new EulerAngle(Math.toRadians(20), 0, Math.toRadians(-6)));
            w.playSound(spot, Sound.ITEM_BOOK_PAGE_TURN, 2f, 1.3f);
            w.playSound(spot, Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.5f, 0.8f);

            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            boolean[] gone = {false};
            KillFx.loop(t -> {
                if (!back[0].isValid()) {
                    for (org.bukkit.entity.ItemDisplay d : all) d.remove();
                    return false;
                }
                // ---- the page: whole until the tear, then each half swings open on its outer edge like a door - out
                // towards the reader - and drops away. Rock steady otherwise, except for a hard shake on each impact
                // (the frame slamming down, the KAPOW landing); it's only re-sent while it's actually moving.
                int sinceSlam = t - FRAME_IN, sinceKapow = t - KAPOW_FROM;
                float shake = 0;
                if (sinceSlam >= 0 && sinceSlam < 4) shake = 0.05f * (1 - sinceSlam / 4f);
                if (sinceKapow >= 0 && sinceKapow < 7) shake = Math.max(shake, 0.1f * (1 - sinceKapow / 7f));
                boolean settle = sinceSlam == 4 || sinceKapow == 7; // one last send to put it back dead centre
                boolean pageMoving = t <= Math.max(BACK_IN, FRAME_IN) || shake > 0 || settle
                        || t >= TEAR && t <= TEAR + FALL + 5 || t >= END - 4; // falling and bouncing, then shrinking away
                float sx = shake > 0 ? (float) r.nextDouble(-shake, shake) : 0, sy = shake > 0 ? (float) r.nextDouble(-shake, shake) : 0;
                for (int s = 0; s < 2 && pageMoving; s++) {
                    float side = s == 0 ? -1 : 1;
                    org.joml.Matrix4f g = new org.joml.Matrix4f().rotateY(-a).translate(sx, sy, 0);
                    float shrink = 1;
                    if (t >= TEAR) {
                        // topples straight out to its side, pivoting on its bottom outer corner, speeding up like a
                        // falling board - lands flat with a little bounce, then goes
                        int f = t - TEAR;
                        double deg;
                        if (f <= FALL) { double k = f / (double) FALL; deg = 90 * k * k; }
                        else if (f <= FALL + 4) deg = 90 - 9 * Math.sin(Math.PI * (f - FALL) / 4.0);
                        else deg = 90;
                        float px = side * W / 2, py = -CENTRE_Y;
                        g.translate(px, py, 0).rotateZ(-side * (float) Math.toRadians(deg)).translate(-px, -py, 0);
                        shrink = (float) Math.min(1, (END - t) / 4.0);
                    }
                    float bs = pop((t - 1) / (double) (BACK_IN - 1)) * shrink;
                    place(back[s], new org.joml.Matrix4f(g).translate(0, 0, BACK_Z).scale(W * bs, H * bs, 1));
                    float fs = 0.001f;
                    if (t >= FRAME_FROM) {
                        double k = Math.min(1, (t - FRAME_FROM) / (double) (FRAME_IN - FRAME_FROM));
                        fs = (float) (1.7 - 0.7 * k * k) * shrink; // slams in from big
                    }
                    // a deep box: its walls run from the front all the way back to the background (a hair past it),
                    // so there's no gap between them from any angle
                    float depth = FRAME_Z - BACK_Z + 0.04f;
                    place(frame[s], new org.joml.Matrix4f(g).translate(0, 0, FRAME_Z - depth / 2).scale(W * fs, H * fs, depth));
                }
                if (t == TEAR + FALL) { // the halves hit the ground
                    w.playSound(spot, Sound.ENTITY_ITEM_FRAME_BREAK, 2f, 0.6f);
                    w.playSound(spot, Sound.BLOCK_WOOD_FALL, 2f, 0.7f);
                    w.playSound(spot, Sound.ITEM_BOOK_PUT, 2f, 0.6f);
                }
                if (t == FRAME_IN) {
                    w.playSound(spot, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 2f, 0.6f);
                    w.playSound(spot, Sound.BLOCK_WOODEN_DOOR_CLOSE, 1.5f, 0.6f);
                }

                // ---- KAPOW!
                if (t >= KAPOW_FROM) {
                    float ks = t <= KAPOW_IN ? pop((t - KAPOW_FROM) / (double) (KAPOW_IN - KAPOW_FROM)) : 1f;
                    float tilt = (float) Math.toRadians(K_TILT + (t > KAPOW_IN ? 3 * Math.sin(t * 0.45) : 0));
                    float ox = KX, oy = KY, oz = KZ;
                    if (t >= TEAR) { // blown off up and out
                        double k = (t - TEAR) / 8.0;
                        ks *= (float) Math.max(0.001, 1 - k);
                        oy += (float) (1.2 * k);
                        oz += (float) (0.8 * k);
                        tilt += (float) Math.toRadians(-60 * k);
                    }
                    org.joml.Matrix4f m = new org.joml.Matrix4f().rotateY(-a).translate(ox, oy, oz).rotateZ(tilt);
                    place(kapow, new org.joml.Matrix4f(m).scale(KW * ks, KH * ks, 1));
                    place(shadow, new org.joml.Matrix4f(m).translate(0.07f, -0.07f, -0.05f).scale(KW * ks, KH * ks, 1));
                }
                if (t == KAPOW_FROM) {
                    w.playSound(spot, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 1.6f);
                    w.playSound(spot, Sound.ENTITY_PLAYER_ATTACK_CRIT, 2f, 0.8f);
                    w.playSound(spot, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 2f, 0.9f);
                }

                // ---- them: a jolt as KAPOW lands, then frozen in the panel; gone with the tear
                if (!gone[0]) {
                    if (!b.isValid()) {
                        gone[0] = true;
                    } else if (t >= TEAR) {
                        Location chest = KillFx.chest(b);
                        b.remove();
                        gone[0] = true;
                        w.spawnParticle(Particle.DUST, chest, 30, 0.3, 0.6, 0.3, 0, INK);
                        w.spawnParticle(Particle.DUST, chest, 18, 0.6, 0.8, 0.4, 0, PAPER);
                        w.playSound(spot, Sound.ITEM_BOOK_PAGE_TURN, 2f, 0.5f);
                        w.playSound(spot, Sound.ENTITY_SHEEP_SHEAR, 2f, 0.6f);
                        w.playSound(spot, Sound.BLOCK_WOOL_BREAK, 2f, 0.7f);
                        w.playSound(spot, Sound.BLOCK_SLIME_BLOCK_BREAK, 1.2f, 0.8f); // the ink splat
                    } else if (t >= KAPOW_FROM && t < KAPOW_FROM + 6) {
                        double j = 0.06 * (1 - (t - KAPOW_FROM) / 6.0);
                        b.teleport(feet.clone().add(r.nextDouble(-j, j), 0.12 + r.nextDouble(-j, j), r.nextDouble(-j, j)));
                    }
                }
                if (t >= END) {
                    for (org.bukkit.entity.ItemDisplay d : all) d.remove();
                    if (!gone[0] && b.isValid()) b.remove();
                    return false;
                }
                return true;
            });
        }
    }

    /**
     * Spider-Verse Portal: a hexagonal multiverse portal tears open behind them, spinning up out of nothing; web strands
     * whip out of it and they're yanked in backwards, shrinking and tumbling into another universe - then it glitches
     * and snaps shut.
     */
    private static final class SpiderVersePortal implements KillEffects.KillEffect {
        private static final int OPEN = 10, GRAB = 14, PULL_END = 40, CLOSE = 50;

        /** 0..1 eased in and out (clamped). */
        private static double smooth(double x) {
            x = Math.max(0, Math.min(1, x));
            return x * x * (3 - 2 * x);
        }
        /** How far behind them it opens, how high its centre is, how big it gets (blocks). */
        private static final double BACK = 1.9, CENTRE_Y = 1.45;
        private static final float SIZE = 2.9f;
        /**
         * The portal's layers, front to back (their item models are {@code killeffect_spiderverse_portal_<name>}): how big
         * as a share of the portal, how far back as a share of its size (times DEPTH_K), and how fast they spin (deg/tick,
         * alternating ways so the tunnel twists).
         */
        private record Layer(String name, float scale, float depth, float spin) {}
        private static final Layer[] LAYERS = {
                new Layer("shell", 1.00f, 0.00f, 1.5f),
                new Layer("frame1", 0.62f, 0.18f, -3.0f),
                new Layer("frame2", 0.44f, 0.34f, 4.5f),
                new Layer("frame3", 0.30f, 0.48f, -6.5f),
                new Layer("back", 1.05f, 0.60f, 0.8f), // wider than the opening, so no gaps show round it from an angle
        };
        private static final float DEPTH_K = 0.75f;
        private static final Particle.DustOptions ORANGE = new Particle.DustOptions(Color.fromRGB(242, 128, 64), 1.2f);
        private static final Particle.DustOptions MAGENTA = new Particle.DustOptions(Color.fromRGB(210, 70, 230), 1.3f);
        private static final Particle.DustOptions BLUE = new Particle.DustOptions(Color.fromRGB(70, 130, 255), 1.3f);
        private static final Particle.DustOptions WEB = new Particle.DustOptions(Color.fromRGB(245, 245, 255), 0.7f);

        @Override
        public String id() {
            return "spiderverseportal";
        }

        @Override
        public String displayName() {
            return "Spider-Verse Portal";
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(stand, at, velocity, 60, this::run);
        }

        /** Size of the portal at tick {@code t}: springs open (overshooting a little), holds, glitches, snaps shut. */
        private static float size(int t, java.util.concurrent.ThreadLocalRandom r) {
            if (t <= OPEN) {
                double k = t / (double) OPEN;
                double back = 1 + 2.2 * Math.pow(k - 1, 3) + 1.2 * Math.pow(k - 1, 2); // ease out, with a little overshoot
                return (float) (SIZE * Math.max(0.02, back));
            }
            if (t <= PULL_END) return SIZE * (1 + 0.03f * (float) Math.sin(t * 0.9)); // breathing
            if (t < CLOSE - 3) return SIZE * (float) r.nextDouble(0.8, 1.12);           // glitching
            double k = (CLOSE - t) / 3.0;
            return (float) (SIZE * Math.max(0.0, k * k));                               // snap
        }

        private void run(ArmorStand b) {
            World w = b.getWorld();
            Location feet = b.getLocation();
            float yaw = feet.getYaw();
            b.setGravity(false);
            double a = Math.toRadians(yaw);
            Vector forward = new Vector(-Math.sin(a), 0, Math.cos(a));
            Location centre = feet.clone().subtract(forward.clone().multiply(BACK)).add(0, CENTRE_Y, 0);
            Location spot = centre.clone();
            spot.setYaw(0);
            spot.setPitch(0);

            org.bukkit.entity.ItemDisplay[] layers = new org.bukkit.entity.ItemDisplay[LAYERS.length];
            for (int i = 0; i < LAYERS.length; i++) {
                org.bukkit.inventory.ItemStack item = new org.bukkit.inventory.ItemStack(Material.STICK);
                item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                        net.kyori.adventure.key.Key.key("minecraft", "killeffect_spiderverse_portal_" + LAYERS[i].name));
                layers[i] = w.spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(item);
                    d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                    d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    d.setViewRange(2f);
                    d.setTransformationMatrix(new org.joml.Matrix4f().rotateY((float) -a).scale(0.01f));
                });
            }
            org.bukkit.entity.ItemDisplay portal = layers[0];
            w.playSound(centre, Sound.BLOCK_PORTAL_TRIGGER, 0.9f, 1.6f);
            w.playSound(centre, Sound.BLOCK_BEACON_ACTIVATE, 2f, 1.6f);
            w.playSound(centre, Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR, 2f, 1.2f);

            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            Location start = feet.clone();
            boolean[] gone = {false};
            // they ride this through the whole pull: it glides between positions (client-side), so they move smoothly
            Location carrierAt = start.clone();
            carrierAt.setYaw(0);
            carrierAt.setPitch(0);
            org.bukkit.entity.ItemDisplay carrier = w.spawn(carrierAt, org.bukkit.entity.ItemDisplay.class, d -> {
                KillFx.tag(d);
                d.setTeleportDuration(2);
            });
            carrier.addPassenger(b);
            KillFx.loop(t -> {
                if (!portal.isValid()) {
                    for (org.bukkit.entity.ItemDisplay l : layers) l.remove();
                    carrier.remove();
                    return false;
                }
                // ---- the portal: its layers stacked back into a tunnel, each spinning its own way, sized for this
                // tick, and each jittering on its own when it glitches
                float s = size(t, r);
                boolean glitching = t > PULL_END && t < CLOSE - 3;
                for (int i = 0; i < LAYERS.length; i++) {
                    Layer l = LAYERS[i];
                    double opening = t <= OPEN ? 360 * (1 - t / (double) OPEN) * (i % 2 == 0 ? 1 : -1) : 0;
                    float spin = (float) Math.toRadians(opening + t * l.spin);
                    float depth = l.depth * s * DEPTH_K;
                    float js = glitching ? 0.12f : 0;
                    layers[i].setInterpolationDelay(0);
                    layers[i].setInterpolationDuration(1);
                    layers[i].setTransformationMatrix(new org.joml.Matrix4f()
                            .translate((float) r.nextDouble(-js - 1e-4, js + 1e-4), (float) r.nextDouble(-js - 1e-4, js + 1e-4), 0)
                            .rotateY((float) -a).translate(0, 0, -depth).rotateZ(spin)
                            .scale(Math.max(0.01f, s * l.scale * (glitching ? (float) r.nextDouble(0.9, 1.1) : 1f))));
                }

                // a swirl of colour round its rim
                double rad = s * 0.45;
                for (int i = 0; i < 3; i++) {
                    double th = r.nextDouble(Math.PI * 2);
                    Vector side = new Vector(Math.cos(a), 0, Math.sin(a)).multiply(Math.cos(th) * rad);
                    Location rim = centre.clone().add(side).add(0, Math.sin(th) * rad, 0);
                    w.spawnParticle(Particle.DUST, rim, 1, 0.05, 0.05, 0.05, 0, i == 0 ? ORANGE : i == 1 ? MAGENTA : BLUE);
                }
                if (t == OPEN) w.playSound(centre, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 2f, 1.4f);

                // ---- them: webbed, yanked in backwards, shrinking and tumbling
                if (!gone[0]) {
                    if (!b.isValid()) {
                        gone[0] = true;
                    } else if (t < PULL_END) {
                        // every tick a small step of one continuous motion, and the body rides a carrier that glides
                        // between positions - no snapping
                        Location at = start.clone();
                        double sc = 1, spin = 0;
                        // pose: head pitch/yaw, body pitch, arms (pitch, roll) each side, legs (pitch) each side
                        double hp, hy, bp, rap, rar, lap, lar, rlp, llp;
                        if (t < GRAB) { // something behind them... they turn, slowly, to look over their shoulder
                            double k = smooth((t - 2) / 9.0);
                            hp = -12 * k; hy = 65 * k; bp = 4 * k;
                            rap = -25 * k; rar = 10 * k; lap = -20 * k; lar = -10 * k;
                            rlp = 0; llp = 0;
                        } else if (t < GRAB + 5) { // the webs catch them: they lunge forward, reaching to get away
                            double k = smooth((t - GRAB) / 4.0);
                            hp = -12 + 2 * k; hy = 65 * (1 - k); bp = 4 + 22 * k;
                            rap = -25 - 115 * k; rar = 10 + 10 * k; lap = -20 - 120 * k; lar = -10 - 15 * k;
                            rlp = -18 * k; llp = 22 * k;
                            at.subtract(forward.clone().multiply(0.35 * k)); // dragged back a step anyway
                        } else { // yanked off their feet and pulled in, flailing, tumbling, shrinking
                            double k = (t - GRAB - 5) / (double) (PULL_END - GRAB - 5);
                            double e = k * k;                                     // speeding up
                            sc = 1 - 0.9 * smooth((k - 0.25) / 0.75);
                            Location from = start.clone().subtract(forward.clone().multiply(0.35));
                            // down the tunnel, past the second frame
                            Location into = centre.clone().subtract(forward.clone().multiply(LAYERS[2].depth * SIZE * DEPTH_K)).subtract(0, 0.9 * sc, 0);
                            at = from.clone().add(into.toVector().subtract(from.toVector()).multiply(e));
                            at.add(0, Math.sin(k * Math.PI) * 0.45, 0);
                            spin = 360 * Math.pow(k, 2.2);                        // one smooth turn, picking up speed
                            double flail = Math.sin(t * 0.9), flail2 = Math.sin(t * 0.9 + 1.7);
                            hp = -10 - 25 * k; hy = 0; bp = 26 - 46 * smooth(k * 1.5); // leaning into it, then thrown back
                            rap = -140 + 25 * flail; rar = 20 + 10 * flail2; lap = -145 + 25 * flail2; lar = -25 - 10 * flail;
                            rlp = -18 + 30 * k + 12 * flail2; llp = 22 + 15 * k - 12 * flail; // legs trailing, kicking
                        }
                        b.setHeadPose(new EulerAngle(Math.toRadians(hp), Math.toRadians(hy), 0));
                        b.setBodyPose(new EulerAngle(Math.toRadians(bp), 0, 0));
                        b.setRightArmPose(new EulerAngle(Math.toRadians(rap), 0, Math.toRadians(rar)));
                        b.setLeftArmPose(new EulerAngle(Math.toRadians(lap), 0, Math.toRadians(lar)));
                        b.setRightLegPose(new EulerAngle(Math.toRadians(rlp), 0, 0));
                        b.setLeftLegPose(new EulerAngle(Math.toRadians(llp), 0, 0));
                        if (sc < 1) scale(b, sc);
                        // move by the carrier, corrected for how high the ride seats them
                        double seat = carrier.isValid() && b.isInsideVehicle() ? b.getLocation().getY() - carrier.getLocation().getY() : 0;
                        Location spot2 = at.clone().subtract(0, seat, 0);
                        spot2.setYaw(0);
                        spot2.setPitch(0);
                        carrier.teleport(spot2, io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
                        b.setRotation(yaw + (float) spin, 0);
                        if (t == GRAB) {
                            w.playSound(centre, Sound.ENTITY_SPIDER_AMBIENT, 2f, 0.7f);
                            w.playSound(feet, Sound.ITEM_TRIDENT_RIPTIDE_1, 2f, 1.3f);
                        }
                        if (t == GRAB + 5) w.playSound(feet, Sound.ENTITY_ENDERMAN_TELEPORT, 1.5f, 0.6f);
                        if (t < GRAB) return true;
                        double k = (t - GRAB) / (double) (PULL_END - GRAB);
                        Location chest = KillFx.chest(b);
                        // the web strands, portal rim to them
                        for (int side = -1; side <= 1; side += 2) {
                            Location from = centre.clone().add(new Vector(Math.cos(a), 0, Math.sin(a)).multiply(side * rad * 0.6));
                            Vector d = chest.toVector().subtract(from.toVector());
                            for (int i = 0; i <= 8; i++) w.spawnParticle(Particle.DUST, from.clone().add(d.clone().multiply(i / 8.0)), 1, 0, 0, 0, 0, WEB);
                        }
                        if (t % 3 == 0) w.playSound(chest, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.5f, (float) (0.6 + k));
                    } else { // through
                        Location chest = KillFx.chest(b);
                        b.remove();
                        carrier.remove();
                        gone[0] = true;
                        w.spawnParticle(Particle.FLASH, centre, 1, 0, 0, 0, 0, Color.WHITE);
                        w.spawnParticle(Particle.DUST, centre, 30, 0.6, 0.6, 0.2, 0, MAGENTA);
                        w.spawnParticle(Particle.DUST, centre, 30, 0.6, 0.6, 0.2, 0, BLUE);
                        w.spawnParticle(Particle.DUST, centre, 20, 0.6, 0.6, 0.2, 0, ORANGE);
                        w.playSound(chest, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 2f, 0.8f);
                        w.playSound(chest, Sound.BLOCK_BEACON_POWER_SELECT, 2f, 1.8f);
                    }
                }

                // ---- it glitches and snaps shut
                if (t > PULL_END && t < CLOSE - 3 && t % 2 == 0) {
                    w.playSound(centre, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, (float) r.nextDouble(0.5, 2.0));
                }
                if (t == CLOSE - 3) w.playSound(centre, Sound.BLOCK_BEACON_DEACTIVATE, 2f, 1.5f);
                if (t >= CLOSE) {
                    w.spawnParticle(Particle.END_ROD, centre, 25, 0.1, 0.1, 0.1, 0.25);
                    w.spawnParticle(Particle.DUST, centre, 20, 0.3, 0.3, 0.3, 0, ORANGE);
                    w.playSound(centre, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 2f, 0.7f);
                    w.playSound(centre, Sound.ENTITY_SHULKER_BULLET_HIT, 2f, 0.6f);
                    for (org.bukkit.entity.ItemDisplay l : layers) l.remove();
                    if (!gone[0] && b.isValid()) b.remove();
                    carrier.remove();
                    return false;
                }
                return true;
            });
        }
    }

    /**
     * Decimation: everything wants them dead. The showpiece effects pile in one after another from every side -
     * tentacles grab them, a hell gate opens in front with its hand reaching, the Midnight Lord swoops in behind, a
     * shark comes up beside them, lightning strikes - while they're held there, thrashing - and then Solar Ember's
     * meteor lands on them and blasts them into bones, their hero's head flying off.
     */
    private static final class Decimation implements KillEffects.KillEffect {
        /** One attacker: its model and particles, when it comes in (ticks), the way it faces (degrees from theirs), its shift (px). */
        private record Wave(String model, String sound, Fx fx, int at, float turn, double shiftPx, java.util.Set<String> skip) {
            Wave(String model, String sound, Fx fx, int at, float turn, double shiftPx) {
                this(model, sound, fx, at, turn, shiftPx, java.util.Set.of());
            }
        }

        private static final Wave[] WAVES = {
                new Wave("tentaclegrasp", "tentacle_grasp", ModelKillEffects::none, 0, 0, 0),
                new Wave("hellgate", "hellgate", ModelKillEffects::hellgate, 8, 0, 0),
                new Wave("midnightlord", "midnightlord", ModelKillEffects::midnight, 16, 180, 0),
                new Wave("sharkattack", "shark_attack", ModelKillEffects::none, 24, 90, 0),
                new Wave("electriczparks", "electriczparks", ModelKillEffects::zparks, 31, 0, 0),
                // its own meteor only drops from a few blocks up: ours (below) comes from way up instead
                new Wave("solarember", "solarember", ModelKillEffects::ember, 37, 0, 0, java.util.Set.of("ef_meteor")),
        };
        /** Solar Ember's meteor lands on them. */
        private static final int HIT = 37 + METEOR_HIT;
        /** The meteor's fall: how long (ticks), from how high and how far off to the side (blocks), and its size. */
        private static final int FALL = 22;
        private static final double FALL_HEIGHT = 40, FALL_SIDE = 10;
        private static final float METEOR_SIZE = 2f;
        /** Solar Ember's meteor pieces (their model numbers) and their joints above the meteor group's pivot (px). */
        private static final int[] METEOR_PARTS = {0, 1};
        private static final float[] METEOR_JOINT_Y = {1, 7};
        /** Solar Ember was converted shrunk by this. */
        private static final float EMBER_K = 0.3f;

        /** Solar Ember's meteor, dropped from high up and a little to the side, speeding up, onto {@code feet}. */
        private static void meteor(World w, Location feet, float yaw) {
            double r = Math.toRadians(yaw);
            Vector side = new Vector(Math.cos(r), 0, Math.sin(r)); // the side their model's meteor came in from
            Location land = feet.clone().add(0, 0.3, 0);
            Location from = land.clone().add(side.clone().multiply(FALL_SIDE)).add(0, FALL_HEIGHT, 0);
            Location spot = from.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            // tilted down its way of travel, as in their model
            org.joml.Matrix4f turn = new org.joml.Matrix4f().rotateY((float) Math.toRadians(-yaw)).scale(METEOR_SIZE)
                    .rotateZ((float) Math.toRadians(-22.5));
            java.util.List<org.bukkit.entity.ItemDisplay> parts = new java.util.ArrayList<>();
            for (int i = 0; i < METEOR_PARTS.length; i++) {
                org.bukkit.inventory.ItemStack item = new org.bukkit.inventory.ItemStack(Material.STICK);
                item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                        net.kyori.adventure.key.Key.key("minecraft", "killeffect_solarember_" + METEOR_PARTS[i]));
                org.joml.Matrix4f m = new org.joml.Matrix4f(turn).translate(0, METEOR_JOINT_Y[i] / 16f, 0)
                        .scale(1f / EMBER_K).scale(-1, 1, -1);
                parts.add(w.spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setItemStack(item);
                    d.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE);
                    d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    d.setTeleportDuration(1);
                    d.setViewRange(4f); // seen from far off, coming in
                    d.setTransformationMatrix(m);
                }));
            }
            w.playSound(feet, Sound.ENTITY_GHAST_SHOOT, 3f, 0.5f);
            w.playSound(feet, Sound.ITEM_FIRECHARGE_USE, 3f, 0.5f);
            KillFx.loop(age -> {
                if (age >= FALL) {
                    for (org.bukkit.entity.ItemDisplay d : parts) d.remove();
                    return false;
                }
                double s = (age / (double) FALL);
                s *= s; // speeding up
                Location at = from.clone().add(land.toVector().subtract(from.toVector()).multiply(s));
                at.setYaw(0);
                at.setPitch(0);
                for (org.bukkit.entity.ItemDisplay d : parts) d.teleport(at);
                Location core = at.clone().add(0, 0.6, 0);
                w.spawnParticle(Particle.FLAME, core, 12, 0.35, 0.35, 0.35, 0.04);
                w.spawnParticle(Particle.LARGE_SMOKE, core, 6, 0.3, 0.3, 0.3, 0.02);
                w.spawnParticle(Particle.LAVA, core, 2, 0.3, 0.3, 0.3, 0);
                if (age % 5 == 0) w.playSound(feet, Sound.ENTITY_BLAZE_SHOOT, 2.5f, 0.4f + age * 0.03f);
                return true;
            });
        }

        @Override
        public String id() {
            return "decimation";
        }

        @Override
        public String displayName() {
            return "Decimation";
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(stand, at, velocity, 60, this::run);
        }

        private void run(ArmorStand b) {
            World w = b.getWorld();
            Location feet = b.getLocation();
            b.setGravity(false);
            float yaw = feet.getYaw();
            BbAnimation.Playback[] pbs = new BbAnimation.Playback[WAVES.length];
            Location[] from = new Location[WAVES.length];
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            boolean[] gone = {false};
            KillFx.loop(t -> {
                if (t == HIT - FALL) meteor(w, feet, yaw);
                for (int i = 0; i < WAVES.length; i++) {
                    Wave wave = WAVES[i];
                    if (t == wave.at) { // in it comes
                        Location f = feet.clone();
                        f.setYaw(yaw + wave.turn);
                        Location origin = f.clone();
                        if (wave.shiftPx != 0) {
                            double a = Math.toRadians(f.getYaw());
                            origin.add(-Math.sin(a) * wave.shiftPx / 16.0, 0, Math.cos(a) * wave.shiftPx / 16.0);
                        }
                        from[i] = f;
                        pbs[i] = BbAnimation.load(wave.model).play(origin, f.getYaw(), 1f, wave.skip);
                        w.playSound(feet, "killeffect." + wave.sound, 2.5f, 1f);
                        if (!gone[0] && b.isValid()) flinch(b, w);
                    }
                    if (pbs[i] != null) {
                        model = pbs[i];
                        wave.fx.at(w, from[i], t - wave.at);
                    }
                }
                if (!gone[0]) {
                    if (!b.isValid()) {
                        gone[0] = true;
                    } else if (t >= HIT) { // the meteor
                        b.teleport(feet);
                        boneBlast(b, feet);
                        gone[0] = true;
                    } else { // held up and thrashing, harder as more of them pile in
                        double k = Math.min(1, t / (double) HIT);
                        double lift = 0.45 * k * k * (3 - 2 * k);
                        double j = 0.03 + 0.09 * k;
                        Location at = feet.clone().add(r.nextDouble(-j, j), lift + r.nextDouble(-j, j) * 0.5, r.nextDouble(-j, j));
                        at.setYaw(yaw + (float) r.nextDouble(-12, 12) * (float) k);
                        b.teleport(at);
                        if (t % 3 == 0) w.spawnParticle(Particle.DUST, KillFx.chest(b), 4, 0.25, 0.4, 0.25, 0, BLOOD);
                    }
                }
                return t < 75;
            });
        }

        /** The meteor lands: they're blasted into a skeleton, bones everywhere - and their hero's head flying off, burning. */
        private static void boneBlast(ArmorStand b, Location feet) {
            World w = b.getWorld();
            Location mid = KillFx.chest(b);
            EntityEquipment eq = b.getEquipment();
            org.bukkit.inventory.ItemStack head = eq != null ? eq.getHelmet() : null;
            b.remove();
            w.spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1, 0, 0, 0, 0);
            w.spawnParticle(Particle.FLAME, mid, 50, 0.5, 0.6, 0.5, 0.2);
            w.spawnParticle(Particle.DUST, mid, 60, 0.9, 0.9, 0.9, 0, BLOOD);
            w.spawnParticle(Particle.BLOCK, mid, 100, 0.5, 0.8, 0.5, 0.3, BONE);
            w.spawnParticle(Particle.LARGE_SMOKE, mid, 30, 0.6, 0.6, 0.6, 0.06);
            w.playSound(mid, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.7f);
            w.playSound(mid, Sound.BLOCK_BONE_BLOCK_BREAK, 1.8f, 0.7f);
            w.playSound(mid, Sound.ENTITY_SKELETON_HURT, 1.4f, 0.6f);
            ShiverMeBonesKillEffect.skeleton(w, feet, mid, feet.getYaw(), new Vector(), false);
            if (head != null && !head.getType().isAir()) {
                java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
                double a = r.nextDouble(Math.PI * 2);
                KillFx.looseHead(feet.clone().add(0, 1.6, 0), head, new Vector(Math.cos(a) * 0.3, 0.75, Math.sin(a) * 0.3), 70, true);
            }
        }

        /** Hit again: a jolt of pain, blood, and the arms flung somewhere new. */
        private static void flinch(ArmorStand b, World w) {
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            Location chest = KillFx.chest(b);
            w.playSound(chest, Sound.ENTITY_PLAYER_HURT, 1.2f, (float) r.nextDouble(0.6, 1.0));
            w.spawnParticle(Particle.DUST, chest, 25, 0.3, 0.5, 0.3, 0, BLOOD);
            w.spawnParticle(Particle.DAMAGE_INDICATOR, chest, 4, 0.3, 0.4, 0.3, 0.1);
            b.setHeadPose(new EulerAngle(Math.toRadians(r.nextDouble(-45, 20)), Math.toRadians(r.nextDouble(-40, 40)), 0));
            b.setBodyPose(new EulerAngle(Math.toRadians(r.nextDouble(-15, 15)), 0, Math.toRadians(r.nextDouble(-10, 10))));
            b.setRightArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-170, -40)), 0, Math.toRadians(r.nextDouble(5, 50))));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-170, -40)), 0, Math.toRadians(r.nextDouble(-50, -5))));
        }
    }

    private static final class Ec implements KillEffects.KillEffect {
        private final String id, name, sound;
        private final Fx fx;
        private final BodyAct body;
        private final float scale;
        /** Pixels to move the model forward, so its grey body (not its origin) lands where the victim stands. */
        private double shiftPx;

        Ec(String id, String name, String sound, Fx fx, BodyAct body) {
            this(id, name, sound, fx, body, 1f);
        }

        Ec(String id, String name, String sound, Fx fx, BodyAct body, float scale) {
            this.id = id;
            this.name = name;
            this.sound = sound;
            this.fx = fx;
            this.body = body;
            this.scale = scale;
        }

        /** Another effect's model to play (default: the one named after this id), leaving out these bones. */
        private String modelId;
        private java.util.Set<String> skip = java.util.Set.of();
        /** A fresh prop per play, ticked alongside the particles, and how long the effect must run for it. */
        private java.util.function.Supplier<Fx> prop;
        private int minTicks = 30;

        Ec shift(double px) {
            this.shiftPx = px;
            return this;
        }

        Ec model(String modelId, String... skip) {
            this.modelId = modelId;
            this.skip = java.util.Set.of(skip);
            return this;
        }

        /** Ticks the prop gets to itself before the model (and its body, particles and sound) starts. */
        private int delay;

        Ec delay(int ticks) {
            this.delay = ticks;
            return this;
        }

        Ec prop(java.util.function.Supplier<Fx> prop, int ticks) {
            this.prop = prop;
            this.minTicks = Math.max(30, ticks);
            return this;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return name;
        }

        @Override
        public void play(LivingEntity victim, Location at, Vector velocity) {
            ArmorStand stand = KillFx.body(victim, at, KillFx::stiff);
            KillFx.afterLanding(stand, at, velocity, 60, this::run);
        }

        private void run(ArmorStand stand) {
            World w = stand.getWorld();
            Location feet = stand.getLocation();
            stand.setGravity(false);
            // KO's letters are flat: turn the model to the nearest player so it reads K.O. (their ModelEngine version
            // faced the killer); the rest keep the way the victim faced
            float yaw = id.equals("knockoutko") ? facingNearestPlayer(feet) + 180f : feet.getYaw();
            Location origin = feet.clone();
            if (shiftPx != 0) {
                double r = Math.toRadians(yaw);
                double d = shiftPx / 16.0 * scale;
                origin.add(-Math.sin(r) * d, 0, Math.cos(r) * d);
            }
            BbAnimation.Playback[] pb = {null};
            Runnable start = () -> {
                pb[0] = BbAnimation.load(modelId != null ? modelId : id).play(origin, yaw, scale, skip);
                w.playSound(feet, "killeffect." + sound, 3f, 1f);
            };
            if (delay == 0) start.run();
            Fx extra = prop != null ? prop.get() : null;
            boolean[] bodyGone = {false};
            KillFx.loop(age -> {
                if (extra != null) extra.at(w, feet, age);
                if (age == delay) start.run();
                int tick = age - delay; // the model's own time
                if (tick < 0) return true; // the prop's opening act
                model = pb[0];
                fx.at(w, feet, tick);
                if (!bodyGone[0]) {
                    if (!stand.isValid() || !body.at(stand, feet, tick)) {
                        bodyGone[0] = true;
                        if (stand.isValid()) stand.remove();
                    }
                }
                return age < minTicks || !bodyGone[0] && tick < 90;
            });
        }
    }

    /** The yaw that turns a model's front toward the nearest player. */
    private static float facingNearestPlayer(Location feet) {
        org.bukkit.entity.Player best = null;
        double bestD = Double.MAX_VALUE;
        for (org.bukkit.entity.Player p : feet.getWorld().getPlayers()) {
            double d = p.getLocation().distanceSquared(feet);
            if (d > 0.25 && d < bestD) {
                bestD = d;
                best = p;
            }
        }
        if (best == null) return feet.getYaw();
        Vector to = best.getLocation().toVector().subtract(feet.toVector());
        return (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
    }

    // ------------------------------------------------------------------ their particles

    private static Location mid(Location feet) {
        return feet.clone().add(0, 1.0, 0);
    }

    private static final Particle.DustTransition DARK = new Particle.DustTransition(Color.fromRGB(0x62, 0x24, 0x61), Color.BLACK, 1.75f);

    private static void bubbly(World w, Location feet, int t) {
        if (t <= 22 && t % 2 == 0) w.spawnParticle(Particle.SPLASH, mid(feet), 10, 0.5, 0.75, 0.5, 0);
        if (t <= 20) w.spawnParticle(Particle.BUBBLE_COLUMN_UP, mid(feet), 25, 0.5, 0.75, 0.5, 0);
    }

    private static void digital(World w, Location feet, int t) {
        if (t > 20) return;
        w.spawnParticle(Particle.END_ROD, mid(feet), 10, 0.5, 1.75, 0.5, 0.08);
        w.spawnParticle(Particle.ELECTRIC_SPARK, mid(feet), 10, 0.5, 1.75, 0.5, 0);
    }

    private static void ash(World w, Location feet, int t) {
        if (t <= 56) {
            w.spawnParticle(Particle.FLAME, mid(feet), 2, 0.5, 1.75, 0.5, 0.02);
            w.spawnParticle(Particle.SMOKE, mid(feet), 10, 0.5, 1.75, 0.5, 0.02);
        }
        if (t <= 56 && t % 2 == 0) w.spawnParticle(Particle.LAVA, feet, 1, 0.5, 0, 0.5, 0);
    }

    private static final org.bukkit.block.data.BlockData DOWN = Material.WHITE_WOOL.createBlockData();

    private static void feathers(World w, Location feet, int t) {
        if (t == 5) w.spawnParticle(Particle.SNOWFLAKE, mid(feet), 40, 0.5, 1.25, 0.5, 0.1);
        // white down drifting to the ground, from the pop on
        if (t >= 3 && t <= 30) {
            int n = t <= 10 ? 18 : 8;
            w.spawnParticle(Particle.FALLING_DUST, feet.clone().add(0, 1.6, 0), n, 1.0, 0.9, 1.0, 0, DOWN);
        }
        if (t == 3) { // and a burst of white specks falling outward
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            for (int i = 0; i < 70; i++) {
                Location at = feet.clone().add(r.nextGaussian() * 0.35, 0.9 + r.nextDouble(1.6), r.nextGaussian() * 0.35);
                Location to = at.clone().add(r.nextGaussian() * 1.3, -r.nextDouble(1.0, 2.4), r.nextGaussian() * 1.3);
                w.spawnParticle(Particle.TRAIL, at, 1, 0, 0, 0, 0, new Particle.Trail(to, Color.WHITE, r.nextInt(28, 50)));
            }
        }
    }

    private static final Particle.DustTransition SAND = new Particle.DustTransition(Color.fromRGB(0xe7, 0xe0, 0xac), Color.BLACK, 1f);

    // ---- Volume 1 (1.16+) particles

    private static void none(World w, Location feet, int t) {}

    private static final Particle.DustOptions SANDY = new Particle.DustOptions(Color.fromRGB(0xe6, 0xc8, 0x7a), 2f);

    private static void quicksand(World w, Location feet, int t) {
        if (t >= 7 && t <= 9) {
            w.spawnParticle(Particle.ASH, mid(feet), 50, 0.5, 1.75, 0.5, 0.25);
            w.spawnParticle(Particle.SMOKE, mid(feet), 50, 0.5, 1.75, 0.5, 0.05);
        }
        if (t <= 18 && t % 2 == 0) w.spawnParticle(Particle.DUST, feet.clone().add(0, 0.3, 0), 20, 1, 1, 1, 0, SANDY);
    }

    /** Their stab spurts come off the crewmate's knife hand; it's in front of them at chest height. */
    private static void knockout(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.EXPLOSION, feet.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
    }

    // ---- Vanilla Volume 5 particles (some fire from a moving part of the model)

    private static final Particle.DustTransition[] AURORA = {
            new Particle.DustTransition(Color.fromRGB(0xff, 0x94, 0xb3), Color.fromRGB(0xff, 0xf6, 0xae), 1.2f),
            new Particle.DustTransition(Color.fromRGB(0xff, 0xf6, 0xae), Color.fromRGB(0x9c, 0xd8, 0xfc), 1.2f),
            new Particle.DustTransition(Color.fromRGB(0x9c, 0xd8, 0xfc), Color.fromRGB(0xff, 0x94, 0xb3), 1.2f),
    };

    private static void constellation(World w, Location feet, int t) {
        if (t == 10) w.spawnParticle(Particle.FLASH, mid(feet), 2, 0, 0, 0, 0, Color.WHITE);
        if (t >= 10 && t <= 46 && t % 2 == 0) w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1.75, 0), 10, 1, 0.35, 1, 0.3);
    }

    private static void jade(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.BLOCK, mid(feet), 100, 0.25, 0.5, 0.25, 0, Material.OXIDIZED_COPPER.createBlockData());
    }

    private static void northstar(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.FLASH, feet.clone().add(0, 1.5, 0), 2, 0, 0, 0, 0, Color.WHITE);
        if (t == 4 || t == 5) {
            w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 1.75, 0), 20, 0.25, 0.25, 0.25, 0.3);
            w.spawnParticle(Particle.WHITE_ASH, feet.clone().add(0, 1.75, 0), 40, 0.25, 0.25, 0.25, 0.3);
        }
    }

    private static final Particle.DustOptions INK = new Particle.DustOptions(Color.BLACK, 3f);

    private static void quill(World w, Location feet, int t) {
        if (model == null) return;
        String part = t == 15 ? "bone5" : t == 20 ? "bone4" : t == 30 ? "bone2" : null;
        if (part != null) w.spawnParticle(Particle.DUST, model.part(part), 10, 0.3, 0.1, 0.3, 0, INK);
    }

    // ---- Halloween set particles (after their MythicMobs skills)

    private static final org.bukkit.block.data.BlockData REDSTONE = Material.REDSTONE_BLOCK.createBlockData();
    private static final Particle.DustTransition HELL = new Particle.DustTransition(Color.fromRGB(0xfd, 0x7a, 0x5e), Color.fromRGB(0xb1, 0x28, 0x32), 3f);
    private static final Particle.DustTransition VAMPIRE = new Particle.DustTransition(Color.fromRGB(0x37, 0x11, 0x15), Color.fromRGB(0xa2, 0x7c, 0xb7), 3f);

    private static Location ahead(Location feet, double blocks) {
        double r = Math.toRadians(feet.getYaw());
        return feet.clone().add(-Math.sin(r) * blocks, 0, Math.cos(r) * blocks);
    }

    private static void hellgate(World w, Location feet, int t) {
        if (t == 0) w.playSound(feet, Sound.ENTITY_PIGLIN_CONVERTED_TO_ZOMBIFIED, 1f, 0.5f);
        if (t > 36 || t % 2 != 0) return;
        Location gate = ahead(feet, 2.45).add(0, 1.2, 0);
        w.spawnParticle(Particle.SMOKE, gate, 3, 0.75, 1.45, 0.75, 0.05);
        w.spawnParticle(Particle.FLAME, gate, 3, 0.75, 0.45, 0.75, 0.03);
        if (t % 4 == 0) w.spawnParticle(Particle.LAVA, gate, 2, 0.75, 1.0, 0.75, 0);
        w.spawnParticle(Particle.DUST_COLOR_TRANSITION, ahead(feet, 1.0).add(0, 0.5, 0), 7, 0.8, 0.15, 0.8, 0, HELL);
    }

    private static void midnight(World w, Location feet, int t) {
        if (t == 0) w.playSound(feet, Sound.ENTITY_ZOGLIN_DEATH, 1f, 0.5f);
        if (t > 27 || t % 3 != 0 || model == null) return;
        Location at = model.part("dracula");
        w.spawnParticle(Particle.DUST_COLOR_TRANSITION, at, 5, 1.5, 1, 1.5, 0, VAMPIRE);
        w.spawnParticle(Particle.LARGE_SMOKE, at, 5, 1.5, 1, 1.5, 0.02);
    }

    // ---- Volume 3 particles (after their MythicMobs mobs; each ran ~20 ticks from the spawn)

    private static final org.bukkit.block.data.BlockData BONE = Material.BONE_BLOCK.createBlockData();

    private static void zparks(World w, Location feet, int t) {
        if (t < 10) {
            w.spawnParticle(Particle.END_ROD, mid(feet), 2, 0.5, 1.75, 0.5, 0.05);
            w.spawnParticle(Particle.FLAME, mid(feet), 2, 0.5, 1.75, 0.5, 0.05);
            w.spawnParticle(Particle.LAVA, feet, 1, 0.1, 0, 0.1, 0);
        }
        if (t < 20) {
            w.spawnParticle(Particle.BLOCK, mid(feet), 10, 0.5, 0.75, 0.5, 0, BONE);
            w.spawnParticle(Particle.SMOKE, mid(feet), 1, 0.5, 0.75, 0.5, 0);
        }
    }

    // ---- Intros set particles (their join particles, run in reverse)

    private static final Particle.DustTransition GOLD = new Particle.DustTransition(Color.fromRGB(0xfb, 0xca, 0x7d), Color.fromRGB(0xff, 0xf1, 0xba), 4f);

    private static void ascendant(World w, Location feet, int t) {
        if (t >= 10 && t <= 50 && t % 2 == 0) {
            w.spawnParticle(Particle.WAX_ON, feet.clone().add(0, 2.5, 0), 1, 1, 1, 1, 0);
            w.spawnParticle(Particle.END_ROD, feet.clone().add(0, 2.5, 0), 1, 1, 1, 1, 0.02);
        }
        if (t >= 25 && t <= 70) w.spawnParticle(Particle.DUST_COLOR_TRANSITION, feet.clone().add(0, 6, 0), 10, 1, 0.05, 1, 0, GOLD);
        if (t == 54) w.spawnParticle(Particle.FLASH, feet.clone().add(0, 5, 0), 1, 0, 0, 0, 0, Color.WHITE);
    }

    private static void ritual(World w, Location feet, int t) {
        if (t == 0) w.spawnParticle(Particle.SOUL, feet, 20, 0.5, 0.2, 0.5, 0.02);
        if (t == 26) {
            w.spawnParticle(Particle.SMOKE, feet.clone().add(0, 1, 0), 200, 0.1, 0.7, 0.1, 0.3);
            w.spawnParticle(Particle.CLOUD, feet.clone().add(0, 1, 0), 50, 0.1, 0.7, 0.1, 0.3);
            w.playSound(feet, Sound.ENTITY_ALLAY_DEATH, 1f, 0.5f);
        }
    }

    private static void ember(World w, Location feet, int t) {
        if (t == 10) {
            w.spawnParticle(Particle.SMOKE, feet, 50, 0.2, 0.2, 0.2, 0.3);
            w.spawnParticle(Particle.FLAME, feet, 50, 0.2, 0.2, 0.2, 0.3);
            w.spawnParticle(Particle.LAVA, feet, 20, 1, 0.1, 1, 0);
        }
    }

    /**
     * Solar Ember's blast on its own (its impact bursts, floor shockwave and cracked crater, no meteor), for any big
     * explosion at {@code blast}. On the ground under it if there's ground within reach; mid-air, just the bursts.
     */
    static void craterBlast(Location blast, float yaw) {
        World w = blast.getWorld();
        Location ground = null;
        for (int dy = 0; dy <= 3; dy++) {
            org.bukkit.block.Block b = w.getBlockAt(blast.getBlockX(), blast.getBlockY() - dy, blast.getBlockZ());
            if (b.getType().isSolid() && dy > 0) {
                ground = new Location(w, blast.getX(), b.getY() + 1, blast.getZ());
                break;
            }
        }
        if (ground != null) {
            BbAnimation.load("solarember").play(ground, yaw, 1f, java.util.Set.of("ef_meteor"), 0.4);
        } else { // no floor to crack: the bursts, centred on the blast
            BbAnimation.load("solarember").play(blast.clone().subtract(0, 0.25, 0), yaw, 1f,
                    java.util.Set.of("ef_meteor", "ef_floor_impact", "ef_cracked"), 0.4);
        }
        w.spawnParticle(Particle.LAVA, ground != null ? ground : blast, 14, 1, 0.1, 1, 0);
    }

    /** The meteor lands at 0.45s. */
    private static final int METEOR_HIT = 9;
    private static final Material[] CHARRED_GORE = {Material.NETHER_WART_BLOCK, Material.REDSTONE_BLOCK, Material.MAGMA_BLOCK, Material.BLACK_CONCRETE};
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.6f);

    /** Solar Ember: they just stand there - then the meteor hits, and they're blown apart, the head flying off burning. */
    private static boolean meteorHit(ArmorStand b, Location feet, int t) {
        if (t < METEOR_HIT) return true;
        World w = b.getWorld();
        Location mid = KillFx.chest(b);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, mid, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.FLAME, mid, 50, 0.5, 0.6, 0.5, 0.2);
        w.spawnParticle(Particle.DUST, mid, 120, 0.9, 0.9, 0.9, 0, BLOOD);
        w.spawnParticle(Particle.BLOCK, mid, 120, 0.6, 0.8, 0.6, 0.3, REDSTONE);
        w.spawnParticle(Particle.LARGE_SMOKE, mid, 30, 0.6, 0.6, 0.6, 0.06);
        w.playSound(mid, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.7f);
        w.playSound(mid, Sound.ENTITY_SLIME_SQUISH, 1.5f, 0.5f);
        KillFx.chunks(mid, 8, CHARRED_GORE, 0.22, 0.45, 0.8);
        EntityEquipment eq = b.getEquipment();
        org.bukkit.inventory.ItemStack head = eq != null ? eq.getHelmet() : null;
        if (head != null && !head.getType().isAir()) {
            java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
            double a = r.nextDouble(Math.PI * 2);
            KillFx.looseHead(feet.clone().add(0, 1.6, 0), head, new Vector(Math.cos(a) * 0.3, 0.75, Math.sin(a) * 0.3), 70, true);
        }
        return false; // the body's gone
    }

    private static void bloom(World w, Location feet, int t) {
        if (t <= 30 && t % 2 == 0) w.playSound(feet, Sound.BLOCK_VINE_STEP, 0.5f, 0.5f);
        if (t == 0) w.playSound(feet, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.7f);
        if (t == 49) w.playSound(feet, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.7f); // the leaf scoops them
        if (t == 60) w.playSound(feet, Sound.ENTITY_SNOW_GOLEM_DEATH, 1f, 0.5f);
    }

    // ------------------------------------------------------------------ what the body does, after their grey body

    /**
     * Follows their grey body: its height (pixels, at times in seconds), gone at {@code vanish} (ticks). Optional:
     * a turn on the spot, arms/legs popping off, and falling flat - armor stands can't lie down, so at that tick the
     * body becomes a prone {@link org.bukkit.entity.Mannequin} in the same gear.
     */
    private static final class Track implements BodyAct {
        private final double[] times, ys;
        private final int vanish;
        private int spinFrom = -1, spinTo, armsAt = -1, legsAt = -1, flatAt = -1;
        private float spinDeg;
        private static final java.util.Map<java.util.UUID, org.bukkit.entity.Mannequin> FLAT = new java.util.HashMap<>();

        Track(double[] times, double[] ys, int vanish) {
            this.times = times;
            this.ys = ys;
            this.vanish = vanish;
        }

        Track spin(int from, int to, float degrees) {
            spinFrom = from;
            spinTo = to;
            spinDeg = degrees;
            return this;
        }

        Track arms(int at) {
            armsAt = at;
            return this;
        }

        Track legs(int at) {
            legsAt = at;
            return this;
        }

        Track flat(int at) {
            flatAt = at;
            return this;
        }

        private double[] zs;

        /** Their grey body also moves forward/back (pixels, + = the way they face), on the same times as the height. */
        Track along(double... zs) {
            this.zs = zs;
            return this;
        }

        private java.util.function.Consumer<ArmorStand> pose;
        private int poseAt = -1;

        /** At {@code tick}, the body takes this pose (e.g. {@link KillFx#reach}). */
        Track pose(int tick, java.util.function.Consumer<ArmorStand> pose) {
            this.poseAt = tick;
            this.pose = pose;
            return this;
        }

        private double z(double sec) {
            return lerp(zs, sec);
        }

        private double[] xs;

        /** ...and sideways (pixels, + = to their right as the model sees it), on the same times. */
        Track side(double... xs) {
            this.xs = xs;
            return this;
        }

        private boolean smooth;
        private static final java.util.Map<java.util.UUID, org.bukkit.entity.ItemDisplay> CARRIER = new java.util.HashMap<>();

        /**
         * A smooth ride: the path is curved through its points (not straight lines between them), and the body rides
         * an invisible display entity - armor stands only send their position every few ticks, so moved directly they
         * stutter, while a display glides between its teleports.
         */
        Track smooth() {
            smooth = true;
            return this;
        }

        private double lerp(double[] vs, double sec) {
            if (vs == null) return 0;
            if (sec <= times[0]) return vs[0];
            for (int i = 0; i < times.length - 1; i++) {
                if (sec <= times[i + 1]) {
                    double s = (sec - times[i]) / (times[i + 1] - times[i]);
                    if (!smooth) return vs[i] + (vs[i + 1] - vs[i]) * s;
                    double p0 = vs[Math.max(0, i - 1)], p1 = vs[i], p2 = vs[i + 1], p3 = vs[Math.min(vs.length - 1, i + 2)];
                    double s2 = s * s, s3 = s2 * s; // Catmull-Rom through the points
                    return 0.5 * (2 * p1 + (-p0 + p2) * s + (2 * p0 - 5 * p1 + 4 * p2 - p3) * s2 + (-p0 + 3 * p1 - 3 * p2 + p3) * s3);
                }
            }
            return vs[vs.length - 1];
        }

        /** Moves the body there: directly, or (smooth) by its carrier, corrected for where the ride actually seats it. */
        private void place(ArmorStand b, Location at) {
            if (!smooth) {
                b.teleport(at);
                return;
            }
            org.bukkit.entity.ItemDisplay carrier = CARRIER.get(b.getUniqueId());
            if (carrier == null || !carrier.isValid()) {
                Location spot = at.clone();
                spot.setYaw(0);
                spot.setPitch(0);
                b.teleport(at);
                carrier = b.getWorld().spawn(spot, org.bukkit.entity.ItemDisplay.class, d -> {
                    KillFx.tag(d);
                    d.setTeleportDuration(2);
                });
                carrier.addPassenger(b);
                CARRIER.put(b.getUniqueId(), carrier);
                return;
            }
            double seat = b.getLocation().getY() - carrier.getLocation().getY(); // how high the ride sits them
            Location spot = at.clone().subtract(0, seat, 0);
            spot.setYaw(0);
            spot.setPitch(0);
            carrier.teleport(spot, io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
            b.setRotation(at.getYaw(), 0);
        }

        private static void dropCarrier(ArmorStand b) {
            org.bukkit.entity.ItemDisplay carrier = CARRIER.remove(b.getUniqueId());
            if (carrier != null) carrier.remove();
        }

        private final java.util.Map<Integer, String[]> hides = new java.util.HashMap<>();

        /** At {@code tick}, these come off: head, chest, arms, hand, legs, feet. */
        Track hide(int tick, String... parts) {
            hides.put(tick, parts);
            return this;
        }

        private double y(double sec) {
            return lerp(ys, sec);
        }

        @Override
        public boolean at(ArmorStand b, Location feet, int t) {
            org.bukkit.entity.Mannequin m = FLAT.get(b.getUniqueId());
            if (t >= vanish) {
                if (m != null) m.remove();
                FLAT.remove(b.getUniqueId());
                dropCarrier(b);
                return false;
            }
            if (t == flatAt) { // down they go
                Location at = feet.clone();
                at.setPitch(0);
                EntityEquipment from = b.getEquipment();
                m = b.getWorld().spawn(at, org.bukkit.entity.Mannequin.class, mm -> {
                    KillFx.tag(mm);
                    mm.setInvulnerable(true);
                    mm.setSilent(true);
                    mm.setInvisible(true);
                    mm.setGravity(false);
                    mm.setDescription(net.kyori.adventure.text.Component.empty());
                    mm.setCustomNameVisible(false);
                    EntityEquipment to = mm.getEquipment();
                    if (from != null && to != null) {
                        to.setHelmet(from.getHelmet());
                        to.setChestplate(from.getChestplate());
                        to.setLeggings(from.getLeggings());
                        to.setBoots(from.getBoots());
                        to.setItemInMainHand(from.getItemInMainHand());
                    }
                });
                m.setBodyYaw(feet.getYaw());
                m.setPose(org.bukkit.entity.Pose.SWIMMING, true);
                FLAT.put(b.getUniqueId(), m);
                b.setInvisible(true);
                if (from != null) {
                    from.setHelmet(null);
                    from.setChestplate(null);
                    from.setLeggings(null);
                    from.setBoots(null);
                    from.setItemInMainHand(null);
                }
            }
            if (m != null) return true; // lying there
            if (t == poseAt && pose != null) pose.accept(b);
            Location at = feet.clone().add(0, y(t / 20.0) / 16.0, 0);
            if (zs != null || xs != null) {
                double yaw = Math.toRadians(feet.getYaw());
                double d = z(t / 20.0) / 16.0, s = lerp(xs, t / 20.0) / 16.0;
                at.add(-Math.sin(yaw) * d + Math.cos(yaw) * s, 0, Math.cos(yaw) * d + Math.sin(yaw) * s);
            }
            if (spinFrom >= 0 && t >= spinFrom) at.setYaw(feet.getYaw() + spinDeg * Math.min(1f, (t - spinFrom) / (float) Math.max(1, spinTo - spinFrom)));
            place(b, at);
            EntityEquipment eq = b.getEquipment();
            String[] off = hides.get(t);
            if (off != null && eq != null) for (String part : off) {
                switch (part) {
                    case "head" -> eq.setHelmet(null);
                    case "chest" -> eq.setChestplate(null);
                    case "arms" -> b.setArms(false);
                    case "hand" -> eq.setItemInMainHand(null);
                    case "legs" -> eq.setLeggings(null);
                    case "feet" -> eq.setBoots(null);
                    case "stand" -> b.setInvisible(true); // the wooden stand itself (its legs show once the gear's off)
                    default -> { }
                }
            }
            if (eq != null && t == armsAt) {
                b.setArms(false);
                eq.setItemInMainHand(null);
            }
            if (eq != null && t == legsAt) {
                eq.setLeggings(null);
                eq.setBoots(null);
            }
            return true;
        }
    }

    private static void scale(ArmorStand b, double s) {
        var a = b.getAttribute(Attribute.SCALE);
        if (a != null) a.setBaseValue(Math.max(0.0625, s));
    }

    /** Glass / Ice / Sand: their statue takes over straight away. */
    private static boolean statue(ArmorStand b, Location feet, int t) {
        return false;
    }

    /** Shrinks away between {@code from} and {@code to}, then gone. */
    private static boolean shrinkOut(ArmorStand b, int t, int from, int to) {
        if (t >= from) scale(b, 1 - (t - from + 1) / (double) (to - from + 1));
        return t < to;
    }

    /** Dark Matter: thrown back, arms reaching up - then lifted and gone (0.85 - 1.0s). */
    private static boolean leanBackRise(ArmorStand b, Location feet, int t) {
        if (t == 0) {
            b.setHeadPose(new EulerAngle(Math.toRadians(-26), 0, 0));
            b.setBodyPose(new EulerAngle(Math.toRadians(-25), 0, 0));
            b.setRightArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(14)));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(-150), 0, Math.toRadians(-14)));
        }
        if (t >= 17) {
            double k = (t - 16) / 4.0;
            b.teleport(feet.clone().add(0, 1.3 * k, 0));
            scale(b, 1 - k);
        }
        return t < 20;
    }

    /** Bubbly Bubble: popped a piece at a time - an arm, then the other arm and a leg, then the rest, the head last. */
    private static boolean limbByLimb(ArmorStand b, Location feet, int t) {
        EntityEquipment eq = b.getEquipment();
        if (eq == null) return t < 12;
        if (t == 3) eq.setItemInMainHand(null);
        if (t == 6) {
            b.setArms(false);
            eq.setBoots(null);
        }
        if (t == 9) {
            eq.setChestplate(null);
            eq.setLeggings(null);
            b.setInvisible(true);
        }
        return t < 12;
    }

    /**
     * Ashes to Ashes, done as "I'll be back": a thumbs up, then they sink slowly into the molten ash at full size,
     * the arm last - with a glowing thumbs up made of particles over the fist, going down with it.
     */
    private static boolean sink(ArmorStand b, Location feet, int t) {
        EntityEquipment eq = b.getEquipment();
        if (t == 4) {
            if (eq != null) eq.setItemInMainHand(null);
            b.setHeadPose(new EulerAngle(Math.toRadians(-10), 0, 0));
        }
        if (t >= 4 && t <= 12) { // the arm comes up: thumbs up
            double k = (t - 4) / 8.0;
            b.setRightArmPose(new EulerAngle(Math.toRadians(-15 - 165 * k), Math.toRadians(10 * k), Math.toRadians(8 * k)));
        }
        double depth = 0;
        if (t >= 10) {
            double k = Math.min(1, (t - 10) / 46.0);
            depth = 2.45 * (k * k * (3 - 2 * k)); // slow in, slow out - down past the fingertips
            b.teleport(feet.clone().subtract(0, depth, 0));
        }
        if (t >= 13 && t <= 54 && t % 2 == 0) thumbsUp(feet); // stays put, hanging where the fist went up
        if (t % 10 == 0 && t >= 10) KillFx.sound(feet, org.bukkit.Sound.BLOCK_LAVA_POP, 0.9f, 0.6f);
        return t < 57;
    }

    /**
     * The thumbs up, in pixels: thumb straight up on the left, four curled fingers stacked to the right with a gap
     * between each, the cuff at the bottom-left (X = molten, H = highlight, C = cuff).
     */
    private static final String[] THUMB = {
            "...HX.......",
            "...HXX......",
            "...HXX......",
            "..HXXX......",
            "..HXXX......",
            "HXXXXXXXXXX.",
            "CXXXXXX.....",
            "CXXXXXXXXXXX",
            "CXXXXXX.....",
            "CXXXXXXXXXX.",
            "CXXXXXX.....",
            "CXXXXXXXXX..",
            "CXXXXXX.....",
            ".XXXXXXXX...",
    };
    private static final Particle.DustOptions CUFF = new Particle.DustOptions(Color.fromRGB(120, 40, 10), 1.0f);
    private static final Particle.DustOptions MOLTEN = new Particle.DustOptions(Color.fromRGB(255, 120, 20), 1.1f);
    private static final Particle.DustOptions MOLTEN_HI = new Particle.DustOptions(Color.fromRGB(255, 220, 90), 1.1f);

    /** Drawn for each nearby player facing them, over the raised fist, sinking as the body does. */
    private static void thumbsUp(Location feet) {
        double yaw = Math.toRadians(feet.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw)); // the stand's right side, where the arm is
        Location centre = feet.clone().add(right.multiply(0.35)).add(0, 2.35 + 0.95, 0);
        double step = 0.1;
        for (org.bukkit.entity.Player p : feet.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(feet) > 64 * 64) continue;
            Vector toward = p.getEyeLocation().toVector().subtract(centre.toVector()).setY(0);
            if (toward.lengthSquared() < 1e-4) toward = new Vector(0, 0, 1);
            toward.normalize();
            Vector side = new Vector(toward.getZ(), 0, -toward.getX());
            for (int row = 0; row < THUMB.length; row++) {
                for (int col = 0; col < THUMB[row].length(); col++) {
                    char c = THUMB[row].charAt(col);
                    if (c == '.') continue;
                    Location at = centre.clone().add(side.clone().multiply((col - THUMB[row].length() / 2.0) * step)).add(0, (THUMB.length / 2.0 - row) * step, 0);
                    p.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, c == 'H' ? MOLTEN_HI : c == 'C' ? CUFF : MOLTEN);
                }
            }
        }
    }
    /** Feather Scatter: they're thrown up a little, swelling - and burst into feathers (0.15s). */
    private static boolean swellPop(ArmorStand b, Location feet, int t) {
        if (t == 0) {
            b.setHeadPose(new EulerAngle(Math.toRadians(-25), 0, 0));
            b.setRightArmPose(new EulerAngle(Math.toRadians(-130), 0, Math.toRadians(40)));
            b.setLeftArmPose(new EulerAngle(Math.toRadians(-130), 0, Math.toRadians(-40)));
        }
        double k = Math.min(1, (t + 1) / 2.0);
        b.teleport(feet.clone().add(0, 0.75 * k, 0));
        scale(b, 1 + 0.5 * k);
        if (t == 2) silhouette(b, feet.clone().add(0, 0.75, 0), 1.5);
        return t < 3;
    }

    /** The body as boxes (x right, y up from the feet, z forward; half-sizes): head, torso, arms, legs. */
    private static final double[][] PARTS = {
            // cx, cy, cz, hx, hy, hz, which colour (0 head, 1 chest, 2 legs, 3 boots)
            {0, 1.75, 0, 0.25, 0.25, 0.25, 0},
            {0, 1.125, 0, 0.25, 0.375, 0.125, 1},
            {0.375, 1.125, 0, 0.125, 0.375, 0.125, 1},
            {-0.375, 1.125, 0, 0.125, 0.375, 0.125, 1},
            {0.125, 0.55, 0, 0.125, 0.2, 0.125, 2},
            {-0.125, 0.55, 0, 0.125, 0.2, 0.125, 2},
            {0.125, 0.17, 0, 0.125, 0.17, 0.125, 3},
            {-0.125, 0.17, 0, 0.125, 0.17, 0.125, 3},
    };

    /**
     * Feather Scatter's after-image: specks over the shape of their body, in their hero's colours, that fall and drift
     * outward - the figure coming apart. TRAIL particles, so they really move.
     */
    private static void silhouette(ArmorStand b, Location base, double size) {
        World w = b.getWorld();
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        EntityEquipment eq = b.getEquipment();
        Color chest = dye(eq != null ? eq.getChestplate() : null, Color.fromRGB(235, 235, 235));
        Color[] colours = {chest, chest, dye(eq != null ? eq.getLeggings() : null, chest), dye(eq != null ? eq.getBoots() : null, chest)};
        double yaw = Math.toRadians(base.getYaw());
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        Location centre = base.clone().add(0, 1.0 * size, 0);
        for (double[] p : PARTS) {
            int n = (int) Math.round(140 * p[3] * p[4] * 4); // more specks on bigger parts
            for (int i = 0; i < Math.max(8, n); i++) {
                double x = (p[0] + r.nextDouble(-p[3], p[3])) * size, y = (p[1] + r.nextDouble(-p[4], p[4])) * size, z = (p[2] + r.nextDouble(-p[5], p[5])) * size;
                Location at = base.clone().add(x * cos - z * sin, y, x * sin + z * cos); // turned the way they faced
                Vector out = at.toVector().subtract(centre.toVector());
                if (out.lengthSquared() < 1e-4) out = new Vector(0, 0.1, 0);
                out.normalize().multiply(r.nextDouble(0.5, 1.6));
                Location to = at.clone().add(out).add(r.nextGaussian() * 0.2, -r.nextDouble(1.2, 2.6), r.nextGaussian() * 0.2);
                Color c = colours[(int) p[6]];
                w.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, new Particle.DustOptions(c, 0.9f));
                w.spawnParticle(Particle.TRAIL, at, 1, 0, 0, 0, 0, new Particle.Trail(to, c, r.nextInt(24, 44)));
            }
        }
    }

    private static Color dye(org.bukkit.inventory.ItemStack item, Color fallback) {
        if (item != null && item.getItemMeta() instanceof org.bukkit.inventory.meta.LeatherArmorMeta m) return m.getColor();
        return fallback;
    }
}
