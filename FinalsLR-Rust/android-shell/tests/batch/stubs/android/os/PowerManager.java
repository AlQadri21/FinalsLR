package android.os;

public class PowerManager {
    public static final int SCREEN_DIM_WAKE_LOCK = 6;
    /** Riwayat wakelock: "acquire", "release". */
    public static final java.util.List<String> EVENTS = new java.util.ArrayList<>();

    public WakeLock newWakeLock(int flags, String tag) {
        return new WakeLock();
    }

    public static class WakeLock {
        public void setReferenceCounted(boolean value) {
        }

        public void acquire(long timeoutMs) {
            EVENTS.add("acquire");
        }

        public void release() {
            EVENTS.add("release");
        }
    }
}
