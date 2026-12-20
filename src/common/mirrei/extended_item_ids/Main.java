package mirrei.extended_item_ids;

/**
 * Runs when ZombieBuddy loads the mod (before any world is loaded).
 *
 * The patch code gets inlined into zombie.world.DictionaryData, which lives in
 * the game's class loader and cannot see this mod's classes. So we publish the
 * Planner through a JDK-visible place (System properties, under a String key)
 * typed as java.util.function.BiConsumer, which both sides can see.
 */
public class Main {
    public static final String REGISTRY_KEY = "mirrei.extended_item_ids.planner";

    public static void main(String[] args) {
        try {
            System.getProperties().put(REGISTRY_KEY, new Planner());
            Planner.log("Loaded. Item/entity ID range extended from 0..32766 to 0..32766 + -32768..-2.");
        } catch (Throwable t) {
            Planner.log("Failed to initialise, vanilla ID limit stays in place: " + t);
        }
    }
}
