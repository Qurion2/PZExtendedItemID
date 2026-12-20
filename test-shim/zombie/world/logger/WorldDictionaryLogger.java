package zombie.world.logger;
// TEST-ONLY shim: the real logger touches GameClient, which needs the running game.
public class WorldDictionaryLogger {
    public static int count = 0;
    public static void reset() {}
    public static void startLogging() {}
    public static void log(Log.BaseLog l) { count++; }
    public static void log(String s) {}
    public static void log(String s, boolean b) {}
    public static void saveLog(String s) {}
}
