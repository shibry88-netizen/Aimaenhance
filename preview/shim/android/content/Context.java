package android.content;

public class Context {

    public java.io.File getFilesDir() { return new java.io.File("/tmp"); }

    public java.io.File getExternalFilesDir(String type) { return new java.io.File("/tmp"); }

    public void registerReceiver(BroadcastReceiver r, IntentFilter f) {}

    public void unregisterReceiver(BroadcastReceiver r) {}

    public java.lang.Object getSystemService(String name) { return null; }
}
