package me.stolyy.heroes.ability;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * How far along an ability is, in shares instead of seconds, so that a rebuilt one with other numbers can carry on from
 * the same point. Every share is 0..1.
 *
 * @param type     the ability's class, to recognise a passive whose place in the list changed
 * @param cooldown share of the cooldown still to wait; 1 for one that was in use, which is over now
 * @param charges  share of the charges still to earn
 * @param ammo     null for abilities without ammo
 * @param children the same for each sub-ability, in order
 */
public record AbilityProgress(Class<?> type, double cooldown, double charges, @Nullable AmmoProgress ammo,
                              List<AbilityProgress> children) {
    /** @param loaded share of the shots left; @param regen share of the wait for the next shot or the whole clip that is over */
    public record AmmoProgress(double loaded, double regen) {}
}
