package android.content;

public class Intent {

    public static final String ACTION_BATTERY_CHANGED = "android.intent.action.BATTERY_CHANGED";

    private String action;

    public Intent() {}

    public Intent(String action) { this.action = action; }

    public String getAction() { return action; }

    public int getIntExtra(String name, int def) { return def; }
}
