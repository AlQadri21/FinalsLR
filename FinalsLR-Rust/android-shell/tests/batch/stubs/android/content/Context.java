package android.content;

import java.io.File;

public class Context {
    public static final String POWER_SERVICE = "power";
    private final File filesDir;

    public Context(File filesDir) {
        this.filesDir = filesDir;
    }

    public Context getApplicationContext() {
        return this;
    }

    public File getFilesDir() {
        return filesDir;
    }

    public Object getSystemService(String name) {
        return new android.os.PowerManager();
    }
}
