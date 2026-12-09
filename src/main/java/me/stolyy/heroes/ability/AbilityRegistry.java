package me.stolyy.heroes.ability;

import me.stolyy.heroes.hero.HeroBuilder;
import me.stolyy.heroes.ability.kit.blade.*;
import me.stolyy.heroes.ability.kit.blud.*;
import me.stolyy.heroes.ability.kit.botmon.*;
import me.stolyy.heroes.ability.kit.bug.*;
import me.stolyy.heroes.ability.kit.bulk.*;
import me.stolyy.heroes.ability.kit.cakemonster.*;
import me.stolyy.heroes.ability.kit.charkole.*;
import me.stolyy.heroes.ability.kit.crossbone.*;
import me.stolyy.heroes.ability.kit.cryomancer.*;
import me.stolyy.heroes.ability.kit.flush.*;
import me.stolyy.heroes.ability.kit.flush2.*;
import me.stolyy.heroes.ability.kit.gravyjones.*;
import me.stolyy.heroes.ability.kit.gravyjones2.*;
import me.stolyy.heroes.ability.kit.greenhood.*;
import me.stolyy.heroes.ability.kit.mrmonster.*;
import me.stolyy.heroes.ability.kit.karakot.*;
import me.stolyy.heroes.ability.kit.marauder.*;
import me.stolyy.heroes.ability.kit.pochita.*;
import me.stolyy.heroes.ability.kit.pug.*;
import me.stolyy.heroes.ability.kit.punishgers.*;
import me.stolyy.heroes.ability.kit.railgunner.*;
import me.stolyy.heroes.ability.kit.redpool.*;
import me.stolyy.heroes.ability.kit.sato.*;
import me.stolyy.heroes.ability.kit.sgt.*;
import me.stolyy.heroes.ability.kit.shoop.*;
import me.stolyy.heroes.ability.kit.skullfire.*;
import me.stolyy.heroes.ability.kit.spooderman.*;
import me.stolyy.heroes.ability.kit.tinman.*;
import me.stolyy.heroes.ability.kit.tinmanator.*;
import me.stolyy.heroes.ability.kit.voidcrawler.*;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.ability.template.FormSwap;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.ability.template.Shockwave;
import me.stolyy.heroes.ability.template.Tether;

public final class AbilityRegistry {

    private AbilityRegistry() {}

    /**
     * THE canonical ability registry — a HARDCODED list. There is no jar-scanning or
     * annotation magic: an ability class that isn't registered here does not exist as far
     * as hero ymls are concerned.
     *
     * <p><b>Failure mode:</b> a yml referencing an unregistered {@code type:} key fails
     * loudly in {@link HeroBuilder} (logged at SEVERE and omitted from the hero so it cannot
     * be instantiated).
     *
     * <p><b>Adding a new ability:</b>
     * <ol>
     *   <li>Create the class under {@code ability/kit/<hero>/} extending a template.</li>
     *   <li>Add {@code HeroBuilder.registerAbility("<key>", ClassName::new);} below.</li>
     *   <li>Reference it from the hero's yml: {@code type: <key>} (keys are lowercased).</li>
     * </ol>
     */
    public static void registerAll() {
        // --- Generic Templates ---
        HeroBuilder.registerAbility("buff", ActiveAbility::new);
        HeroBuilder.registerAbility("dash", Dash::new);
        HeroBuilder.registerAbility("cone", Cone::new);
        HeroBuilder.registerAbility("hitscan", Hitscan::new);
        HeroBuilder.registerAbility("projectile", Projectile::new);
        HeroBuilder.registerAbility("shockwave", Shockwave::new);
        HeroBuilder.registerAbility("tether", Tether::new);
        HeroBuilder.registerAbility("protean", ProteanAbility::new);
        HeroBuilder.registerAbility("formswap", FormSwap::new);

        // --- Blade ---
        HeroBuilder.registerAbility("bladedash", BladeDash::new);
        HeroBuilder.registerAbility("bladeslash", BladeSlash::new);
        HeroBuilder.registerAbility("bladeshrine", BladeShrine::new);
        HeroBuilder.registerAbility("swordthrow", SwordThrow::new);

        // --- Blud ---
        HeroBuilder.registerAbility("bludstream", BludStream::new);
        HeroBuilder.registerAbility("bludsplash", BludSplash::new);
        HeroBuilder.registerAbility("evilkitchen", EvilKitchen::new);
        HeroBuilder.registerAbility("bluddoping", BludDoping::new);
        HeroBuilder.registerAbility("bluddopingdrop", BludDopingDrop::new);

        // --- Botmon ---
        HeroBuilder.registerAbility("botclaw", Botclaw::new);
        HeroBuilder.registerAbility("botmobile", Botmobile::new);

        // --- Bug ---
        HeroBuilder.registerAbility("bugspell", BugSpell::new);
        HeroBuilder.registerAbility("bugvoidbeast", BugVoidBeast::new);
        HeroBuilder.registerAbility("bugcharms", BugCharms::new);

        // --- Bulk ---
        HeroBuilder.registerAbility("bulkcar", BulkCar::new);
        HeroBuilder.registerAbility("bulksmash", BulkSmash::new);
        HeroBuilder.registerAbility("bulkslam", BulkSlam::new);

        // --- CakeMonster ---
        HeroBuilder.registerAbility("goodbaker", GoodBaker::new);

        // --- Charkole ---
        HeroBuilder.registerAbility("fireball", Fireball::new);
        HeroBuilder.registerAbility("flamethrower", Flamethrower::new);
        HeroBuilder.registerAbility("blastfurnace", BlastFurnace::new);
        HeroBuilder.registerAbility("flamepillar", FlamePillar::new);
        HeroBuilder.registerAbility("flamedash", FlameDash::new);

        // --- Crossbone ---
        HeroBuilder.registerAbility("barrage", CrossboneCrossbow::new);
        HeroBuilder.registerAbility("fireworkshot", FireworkShot::new);
        HeroBuilder.registerAbility("thundershot", Thundershot::new);
        HeroBuilder.registerAbility("ropedarrow", RopedArrow::new);
        HeroBuilder.registerAbility("quiver", Quiver::new);

        // --- Cryomancer ---
        HeroBuilder.registerAbility("cryomancerfrostbolt", CryomancerFrostbolt::new);
        HeroBuilder.registerAbility("cryomancertimewarp", CryomancerTimeWarp::new);
        HeroBuilder.registerAbility("cryomancerfrostaura", CryomancerFrostAura::new);

        // --- Flush ---
        HeroBuilder.registerAbility("lightningblitz", LightningBlitz::new);
        HeroBuilder.registerAbility("speedforcebarrage", SpeedForceBarrage::new);
        HeroBuilder.registerAbility("lightningrun", LightningRun::new);
        HeroBuilder.registerAbility("momentum", Momentum::new);
        HeroBuilder.registerAbility("lightningphase", LightningPhase::new);
        HeroBuilder.registerAbility("speedburst", SpeedBurst::new);

        // --- Flush 2 ---
        HeroBuilder.registerAbility("lightningblitz2", LightningBlitz2::new);
        HeroBuilder.registerAbility("lightningphase2", LightningPhase2::new);
        HeroBuilder.registerAbility("flurry2", Flurry2::new);
        HeroBuilder.registerAbility("speedsterrush", SpeedsterRush::new);

        // --- Gravy Jones ---
        HeroBuilder.registerAbility("cannon", Cannon::new);
        HeroBuilder.registerAbility("whirlpool", Whirlpool::new);
        HeroBuilder.registerAbility("kraken", Kraken::new);
        HeroBuilder.registerAbility("flintlock", Flintlock::new);
        HeroBuilder.registerAbility("powderkegs", PowderKegs::new);

        // --- Gravy Jones 2 ---
        HeroBuilder.registerAbility("powderkegs2", PowderKegs2::new);
        HeroBuilder.registerAbility("whirlpool2", Whirlpool2::new);
        HeroBuilder.registerAbility("kraken2", Kraken2::new);
        HeroBuilder.registerAbility("cannonrecoil", CannonRecoil::new);

        // --- Green Hood ---
        HeroBuilder.registerAbility("arrow", GreenHoodBow::new);
        HeroBuilder.registerAbility("ballista", Ballista::new);
        HeroBuilder.registerAbility("tripminearrow", TripmineArrow::new);
        HeroBuilder.registerAbility("tripminedetonate", TripmineDetonate::new);
        HeroBuilder.registerAbility("netarrow", NetArrow::new);
        HeroBuilder.registerAbility("thunderarrow", ThunderArrow::new);

        // Mr. Monster
        HeroBuilder.registerAbility("monsterleap", MonsterLeap::new);
        HeroBuilder.registerAbility("faultlinewave", FaultlineWave::new);
        HeroBuilder.registerAbility("faultlinedunk", FaultlineDunk::new);
        HeroBuilder.registerAbility("monstergrab", MonsterGrab::new);
        HeroBuilder.registerAbility("monsterrage", MonsterRage::new);
        HeroBuilder.registerAbility("seismicecho", SeismicEcho::new);

        // --- Karakot ---
        HeroBuilder.registerAbility("kiblast", KiBlast::new);
        HeroBuilder.registerAbility("karakotteleport", Teleport::new);

        // --- Marauder ---
        HeroBuilder.registerAbility("marauderlightning", MarauderLightning::new);
        HeroBuilder.registerAbility("maraudergrip", MarauderGrip::new);
        HeroBuilder.registerAbility("maraudersaberthrow", MarauderSaberThrow::new);

        // --- Pochita ---
        HeroBuilder.registerAbility("chainrev", ChainRev::new);
        HeroBuilder.registerAbility("chainslash", ChainSlash::new);
        HeroBuilder.registerAbility("chainhook", ChainHook::new);
        HeroBuilder.registerAbility("heroofhell", HeroOfHell::new);

        // --- Pug ---
        HeroBuilder.registerAbility("pugbork", PugBork::new);
        HeroBuilder.registerAbility("pugintruders", PugIntruders::new);
        HeroBuilder.registerAbility("pugpounce", PugPounce::new);

        // --- Punishgers ---
        HeroBuilder.registerAbility("punishgersweapon", PunishgersWeapon::new);
        HeroBuilder.registerAbility("punishgerssecondary", PunishgersSecondary::new);
        HeroBuilder.registerAbility("punishgersminigun", PunishgersMinigun::new);
        HeroBuilder.registerAbility("punishgersmolotov", PunishgersMolotov::new);
        HeroBuilder.registerAbility("heavytracer", HeavyTracer::new);
        HeroBuilder.registerAbility("executioner", Executioner::new);

        // --- Railgunner ---
        HeroBuilder.registerAbility("railgun", RailgunShot::new);
        HeroBuilder.registerAbility("satchel", Satchel::new);
        HeroBuilder.registerAbility("volatilesatchel", VolatileSatchel::new);
        HeroBuilder.registerAbility("clusterbuck", Clusterbuck::new);
        HeroBuilder.registerAbility("deadeye", Deadeye::new);

        // --- Redpool ---
        HeroBuilder.registerAbility("redpoolprimary", RedpoolPrimary::new);
        HeroBuilder.registerAbility("redpoolult", RedpoolUlt::new);
        HeroBuilder.registerAbility("twindeagles", TwinDeagles::new);
        HeroBuilder.registerAbility("katanadash", KatanaDash::new);
        HeroBuilder.registerAbility("chimichanga", Chimichanga::new);
        HeroBuilder.registerAbility("throughmyself", ThroughMyself::new);
        HeroBuilder.registerAbility("notdeadyet", NotDeadYet::new);
        HeroBuilder.registerAbility("kebab", Kebab::new);

        // --- Sato ---
        HeroBuilder.registerAbility("bloo", Bloo::new);
        HeroBuilder.registerAbility("radd", Radd::new);
        HeroBuilder.registerAbility("combinatorics", Combinatorics::new);
        HeroBuilder.registerAbility("satoblink", SatoBlink::new);
        HeroBuilder.registerAbility("satorelease", SatoRelease::new);
        HeroBuilder.registerAbility("foureyes", FourEyes::new);

        // --- Sgt Shield ---
        HeroBuilder.registerAbility("parry", Parry::new);
        HeroBuilder.registerAbility("shieldbash", ShieldBash::new);
        HeroBuilder.registerAbility("ricochet", Ricochet::new);
        HeroBuilder.registerAbility("shieldofjustice", ShieldOfJustice::new);

        // --- Shoop ---
        HeroBuilder.registerAbility("shoopsecondary", ShoopSecondary::new);
        HeroBuilder.registerAbility("shoopsmash", ShoopSmash::new);
        HeroBuilder.registerAbility("shooprtl", ShoopRTL::new);

        // --- Skullfire ---
        HeroBuilder.registerAbility("skullfiredeagle", SkullfireDeagle::new);
        HeroBuilder.registerAbility("skullfireblazingdeagle", SkullfireBlazingDeagle::new);
        HeroBuilder.registerAbility("skullfirebullseye", SkullfireBullseye::new);

        // --- Spooderman ---
        HeroBuilder.registerAbility("spooderweb", SpooderWeb::new);
        HeroBuilder.registerAbility("spooderclimb", SpooderClimb::new);
        HeroBuilder.registerAbility("spooderfriends", SpooderFriends::new);
        HeroBuilder.registerAbility("cavespooderman", CaveSpooderman::new);

        // --- Tinman ---
        HeroBuilder.registerAbility("nukeseekingmissiles", NukeSeekingMissiles::new);
        HeroBuilder.registerAbility("overload", Overload::new);

        // --- Tinmanator ---
        HeroBuilder.registerAbility("termshotgun", TermShotgun::new);
        HeroBuilder.registerAbility("shotgunreload", ShotgunReload::new);
        HeroBuilder.registerAbility("throatgrab", ThroatGrab::new);
        HeroBuilder.registerAbility("overclock", Overclock::new);
        HeroBuilder.registerAbility("motorcycle", Motorcycle::new);
        HeroBuilder.registerAbility("kamikazebike", KamikazeBike::new);

        // --- VoidCrawler ---
        HeroBuilder.registerAbility("voidteleboom", VoidTeleboom::new);
        HeroBuilder.registerAbility("voidshadowfury", VoidShadowFury::new);
        HeroBuilder.registerAbility("voidenergy", VoidEnergy::new);

        // --- Minions ---
        HeroBuilder.registerAbility("spooderbuddyclimb", SpooderClimb::new);

        // --- Mobility ---
        HeroBuilder.registerMobility("skullmobility", (stats, config, skin) -> new SkullMobility(stats, config));
        HeroBuilder.registerMobility("botglide", (stats, config, skin) -> new Botglide(stats, config));
        HeroBuilder.registerMobility("defecake", Defecake::new);
        HeroBuilder.registerMobility("marauderdarkjump", (stats, config, skin) -> new MarauderDarkJump(stats, config));
        HeroBuilder.registerMobility("deadpoolparkour", (stats, config, skin) -> new DeadpoolParkour(stats, config));
        HeroBuilder.registerMobility("bladeparkour", (stats, config, skin) -> new BladeParkour(stats, config));

        GreenHoodListener.initialize();
        CrossboneListener.initialize();
        MonsterGrab.initialize();
        TinmanatorListener.initialize();
        GravyListener.initialize();
    }
}
