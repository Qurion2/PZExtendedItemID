package mirrei.extended_item_ids;

import me.zed_0xff.zombie_buddy.annotations.Patch;

/**
 * ZombieBuddy 3.x build. Identical to the 2.x build except for the import.
 *
 * Keep this body tiny: it is copied into zombie.world.DictionaryData and may only
 * reference JDK classes. All real logic is in Planner.
 */
@Patch(className = "zombie.world.DictionaryData", methodName = "parseInfoLoadList")
public class Patch_DictionaryData {
    @Patch.OnEnter
    @SuppressWarnings("unchecked")
    public static void enter(@Patch.This Object self, @Patch.Argument(0) Object loadList) {
        Object planner = System.getProperties().get("mirrei.extended_item_ids.planner");
        if (planner instanceof java.util.function.BiConsumer) {
            ((java.util.function.BiConsumer<Object, Object>) planner).accept(self, loadList);
        }
    }
}
