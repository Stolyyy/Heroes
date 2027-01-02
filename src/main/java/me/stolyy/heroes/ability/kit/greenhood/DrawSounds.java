package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.configuration.ConfigurationSection;

/**
 * What the bow sounds like while it is drawn, up to full draw. Barrage, Ballista and Tripmine Arrow each have
 * their own set in their {@code visuals}, so players can hear which shot is loaded.
 *
 * @param ready        the bow can fire
 * @param gain         half draw, full draw, then each arrow gained by overcharging
 * @param gainPitchAdd pitch added to {@code gain} for each one after the first
 * @param full         full draw
 */
record DrawSounds(SoundEffect ready, SoundEffect gain, double gainPitchAdd, SoundEffect full) {
    static DrawSounds fromConfig(ConfigurationSection visuals) {
        return new DrawSounds(
                new SoundEffect(Configs.requireSection(visuals, "draw_ready_sound")),
                new SoundEffect(Configs.requireSection(visuals, "arrow_gain_sound")),
                Configs.requireDouble(visuals, "arrow_gain_pitch_add"),
                new SoundEffect(Configs.requireSection(visuals, "full_draw_sound")));
    }
}
