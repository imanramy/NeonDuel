package com.hermes.duel;

/**
 * Win/loss bookkeeping, kept separately for duels and solo practice (pure Java, JVM-testable).
 * Every finished match is recorded exactly once by the caller; nothing here de-duplicates.
 */
public final class RoundStats {

    public static final class Bucket {
        public int wins, losses, bestRally, streak;

        public Bucket() {}

        public Bucket(int wins, int losses, int bestRally, int streak) {
            this.wins = wins;
            this.losses = losses;
            this.bestRally = bestRally;
            this.streak = streak;
        }
    }

    private RoundStats() {}

    /** Records one finished match into the bucket. */
    public static void record(Bucket b, boolean won, int maxRally) {
        if (won) {
            b.wins++;
            b.streak++;
        } else {
            b.losses++;
            b.streak = 0;
        }
        if (maxRally > b.bestRally) b.bestRally = maxRally;
    }

    public static Bucket empty() {
        return new Bucket();
    }
}
