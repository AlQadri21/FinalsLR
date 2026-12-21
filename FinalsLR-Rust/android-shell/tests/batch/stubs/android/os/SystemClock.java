package android.os;

/** Jam virtual: tidur berjam-jam selesai seketika. */
public final class SystemClock {
    public static long now;
    /** James menekan Stop pada jam ini. */
    public static long stopAt = Long.MAX_VALUE;
    public static Runnable stop = () -> { };

    public static long elapsedRealtime() {
        return now;
    }

    public static void sleep(long ms) {
        now += ms;
        if (now >= stopAt) {
            stop.run();
        }
        if (now > 48L * 60L * 60L * 1000L) {
            throw new IllegalStateException("batch tidak pernah selesai");
        }
    }
}
