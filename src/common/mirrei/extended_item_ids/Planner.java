package mirrei.extended_item_ids;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

import zombie.world.DictionaryInfo;
import zombie.world.ItemInfo;
import zombie.world.WorldDictionaryException;

/**
 * Runs just before vanilla DictionaryData.parseInfoLoadList() hands out new IDs.
 *
 * Vanilla hands out IDs 0..32766 from one shared counter (items and entities)
 * and throws "Max item ID value reached for WorldDictionary!" at 32767.
 * The signed-short range -32768..-2 is never used by vanilla, and every
 * consumer of these IDs stores/compares them as raw shorts, so we let the
 * counter continue there. -1 stays reserved: the game uses it as "unset".
 *
 * We never touch the vanilla check itself. A negative counter always passes
 * "nextInfoId < 32767", so all we ever do is move the counter.
 *
 * A batch that does not fit the rest of the vanilla range is split in two
 * (a new game with a large mod list looks like this: everything arrives as
 * one batch):
 *   1. the first new entries that still fit below 32767 are passed to
 *      vanilla parseInfoLoadList() on their own, so vanilla registers them
 *      with positive IDs exactly as usual;
 *   2. the counter is moved to -32768 and the original call continues with
 *      the full list. The entries from step 1 are now known, so vanilla takes
 *      its "already registered" branch for them, which changes nothing for an
 *      entry that was just registered; the remaining new entries get IDs from
 *      the extended range.
 */
public final class Planner implements BiConsumer<Object, Object> {

    static final String LOG_PREFIX = "[ExtendedItemIDs] ";

    /** Vanilla: an ID may be assigned only while counter < 32767, so the last positive ID is 32766. */
    static final int POSITIVE_LIMIT = 32767;
    /** First ID of the extended range. */
    static final short NEGATIVE_START = Short.MIN_VALUE; // -32768
    /** Last usable extended ID is -2; -1 means "unset" in vanilla. */
    static final int NEGATIVE_LIMIT = -1;
    /** Number of IDs in -32768..-2. */
    static final int NEGATIVE_CAPACITY = NEGATIVE_LIMIT - NEGATIVE_START; // 32767

    private final Field fNextInfoId;
    private final Field fItemTypeToInfoMap;
    private final Field fEntityTypeToInfoMap;
    private final Field fItemIdToInfoMap;
    private final Field fEntityIdToInfoMap;
    private final Method mParseInfoLoadList;

    public Planner() throws ReflectiveOperationException {
        Class<?> dd = Class.forName("zombie.world.DictionaryData");
        fNextInfoId          = open(dd, "nextInfoId");
        fItemTypeToInfoMap   = open(dd, "itemTypeToInfoMap");
        fEntityTypeToInfoMap = open(dd, "entityTypeToInfoMap");
        fItemIdToInfoMap     = open(dd, "itemIdToInfoMap");
        fEntityIdToInfoMap   = open(dd, "entityIdToInfoMap");
        if (fNextInfoId.getType() != short.class) {
            throw new IllegalStateException("nextInfoId is no longer a short; game changed, refusing to patch");
        }
        mParseInfoLoadList = dd.getDeclaredMethod("parseInfoLoadList", Map.class);
        mParseInfoLoadList.setAccessible(true);
    }

    private static Field open(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /**
     * How a batch is assigned: the first `positiveFirst` new entries get vanilla IDs
     * (0 = none), then the counter is set to `counter` for the rest.
     */
    record Plan(int positiveFirst, short counter) {}

    /** Called from the inlined advice with (DictionaryData this, Map loadList). */
    @Override
    public void accept(Object dictionaryData, Object loadList) {
        try {
            Map<?, ?> list = (Map<?, ?>) loadList;
            Map<?, ?> itemTypes = (Map<?, ?>) fItemTypeToInfoMap.get(dictionaryData);
            Map<?, ?> entityTypes = (Map<?, ?>) fEntityTypeToInfoMap.get(dictionaryData);

            short next = fNextInfoId.getShort(dictionaryData);
            int needed = countNewEntries(list, itemTypes, entityTypes);
            boolean negativeInUse =
                    hasNegativeKey((Map<?, ?>) fItemIdToInfoMap.get(dictionaryData)) ||
                    hasNegativeKey((Map<?, ?>) fEntityIdToInfoMap.get(dictionaryData));

            Plan plan = plan(next, needed, negativeInUse);
            int extended = needed - plan.positiveFirst();

            if (plan.counter() != next) {
                if (plan.positiveFirst() > 0) {
                    log("Batch of " + needed + " new entries does not fit the vanilla range (counter " + next
                            + "). Assigning the first " + plan.positiveFirst() + " up to 32766, the remaining "
                            + extended + " from " + plan.counter() + ".");
                    // Vanilla registers this part with positive IDs. Our advice runs again for this
                    // nested call, sees that it fits, and leaves it alone.
                    mParseInfoLoadList.invoke(dictionaryData,
                            firstNewEntries(list, itemTypes, entityTypes, plan.positiveFirst()));
                } else {
                    log("Vanilla ID range is full (counter " + next + ", " + needed
                            + " new entries). Continuing in extended range from " + plan.counter() + ".");
                }
                fNextInfoId.setShort(dictionaryData, plan.counter());
            }
            if (plan.counter() < 0 && extended > 0) {
                int left = NEGATIVE_LIMIT - (plan.counter() + extended);
                log("Assigning " + extended + " new IDs in extended range; " + left + " extended IDs left after this.");
            }
        } catch (WorldDictionaryException e) {
            sneakyThrow(e);
        } catch (InvocationTargetException e) {
            sneakyThrow(e.getCause()); // vanilla's own exception from the first part, unchanged
        } catch (ReflectiveOperationException e) {
            // Should not happen (members checked in constructor). Fall back to vanilla behaviour.
            log("Reflection failed, leaving vanilla behaviour untouched: " + e);
        }
    }

    /** Same test vanilla uses to decide whether an entry gets a new ID. */
    static boolean isNew(Object o, Map<?, ?> itemTypeMap, Map<?, ?> entityTypeMap) {
        DictionaryInfo<?> info = (DictionaryInfo<?>) o;
        Map<?, ?> typeMap = (info instanceof ItemInfo) ? itemTypeMap : entityTypeMap;
        return typeMap.get(info.getFullType()) == null && !info.isObsolete();
    }

    static int countNewEntries(Map<?, ?> loadList, Map<?, ?> itemTypeMap, Map<?, ?> entityTypeMap) {
        int needed = 0;
        for (Object o : loadList.values()) {
            if (isNew(o, itemTypeMap, entityTypeMap)) needed++;
        }
        return needed;
    }

    /** The first `count` new entries of the batch, in the batch's own order. */
    static Map<Object, Object> firstNewEntries(Map<?, ?> loadList, Map<?, ?> itemTypeMap,
                                               Map<?, ?> entityTypeMap, int count) {
        Map<Object, Object> part = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : loadList.entrySet()) {
            if (part.size() == count) break;
            if (isNew(e.getValue(), itemTypeMap, entityTypeMap)) part.put(e.getKey(), e.getValue());
        }
        return part;
    }

    static boolean hasNegativeKey(Map<?, ?> idMap) {
        for (Object k : idMap.keySet()) {
            if (k instanceof Short s && s < 0) return true;
        }
        return false;
    }

    /**
     * Decide how a batch of `needed` new entries is assigned when the counter stands at `next`.
     * Pure function, unit-tested.
     */
    static Plan plan(short next, int needed, boolean negativeInUse) throws WorldDictionaryException {
        if (needed <= 0) return new Plan(0, next);

        if (next >= 0) {
            int positiveFree = Math.max(POSITIVE_LIMIT - next, 0);
            if (needed <= positiveFree) return new Plan(0, next); // vanilla range still fits this batch
            if (negativeInUse) {
                throw new WorldDictionaryException(LOG_PREFIX + "Counter is positive but negative IDs already exist. "
                        + "Dictionary is in an unexpected state; refusing to continue.");
            }
            int extended = needed - positiveFree;
            if (extended > NEGATIVE_CAPACITY) {
                throw new WorldDictionaryException(LOG_PREFIX + "Item/entity IDs exhausted: " + needed
                        + " new entries, only " + (positiveFree + NEGATIVE_CAPACITY) + " IDs left in total ("
                        + positiveFree + " normal + " + NEGATIVE_CAPACITY + " extended, -2 is the last usable ID).");
            }
            return new Plan(positiveFree, NEGATIVE_START);
        }

        // Already in the extended range: IDs next .. next+needed-1 must all be <= -2
        if (next + needed > NEGATIVE_LIMIT) {
            int free = NEGATIVE_LIMIT - next;
            throw new WorldDictionaryException(LOG_PREFIX + "Extended ID range exhausted: "
                    + needed + " new entries, only " + Math.max(free, 0) + " IDs left (-2 is the last usable ID).");
        }
        return new Plan(0, next);
    }

    static void log(String msg) {
        String line = LOG_PREFIX + msg;
        try {
            zombie.debug.DebugLog.log(line);
        } catch (Throwable t) {
            System.out.println(line);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable t) throws T {
        throw (T) t;
    }
}
