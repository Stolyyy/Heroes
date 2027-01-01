package me.stolyy.heroes.hero;

/**
 * Tells separate right-clicks apart from a held button. The client only sends use packets, one per click and one
 * every {@value #HOLD_GAP} ticks while the button is down, so a click that follows another by about that long looks
 * like the start of a hold. Such a one waits: another packet after the same gap means the button is held, silence
 * means it was a click.
 */
final class UseClicks {
    private static final int HOLD_GAP = 4;
    /** Packets arrive up to this much early or late. */
    private static final int JITTER = 1;

    private int lastPacket = Integer.MIN_VALUE / 2;
    private int undecidedSince = -1;
    private boolean holding;
    private int clicks;

    void onPacket(int tick) {
        int gap = tick - lastPacket;
        lastPacket = tick;
        if (Math.abs(gap - HOLD_GAP) > JITTER) {
            // Too quick or too late to be a held button. Anything still undecided was a click as well.
            if (undecidedSince >= 0) clicks++;
            holding = false;
            undecidedSince = -1;
            clicks++;
        } else if (undecidedSince >= 0 || holding) {
            holding = true;
            undecidedSince = -1;
        } else {
            undecidedSince = tick;
        }
    }

    /** True once per click. */
    boolean take(int tick) {
        if (undecidedSince >= 0 && tick - undecidedSince > HOLD_GAP + JITTER) {
            undecidedSince = -1;
            clicks++;
        }
        if (clicks == 0) return false;
        clicks--;
        return true;
    }

    /** Forgets the clicks so far: the last one was just used for something else. */
    void clear() {
        clicks = 0;
    }
}
