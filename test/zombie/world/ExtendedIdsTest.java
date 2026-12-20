package zombie.world;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Drives the REAL game classes (DictionaryData.parseInfoLoadList etc.) with the mod's Planner.
 * Only ByteBuddy's inlining step is simulated: we call the advice method by hand before the
 * vanilla method, exactly as the inlined advice would.
 */
public class ExtendedIdsTest {
    static int fails = 0;
    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) fails++;
    }

    static Field fNext;
    static short next(DictionaryData dd) throws Exception { return fNext.getShort(dd); }
    static void setNext(DictionaryData dd, int v) throws Exception { fNext.setShort(dd, (short) v); }

    static Map<String, ItemInfo> items(String prefix, int n) {
        Map<String, ItemInfo> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            ItemInfo it = new ItemInfo();
            it.name = prefix + i;
            it.moduleName = "TestMod";
            it.fullType = "TestMod." + prefix + i;
            it.modId = "testmod";
            it.isModded = true;
            m.put(it.fullType, it);
        }
        return m;
    }

    // Simulates the inlined advice + vanilla method, i.e. what the patched method does.
    static void patchedParse(DictionaryData dd, Map<String, ItemInfo> list, Method advice) throws Exception {
        advice.invoke(null, dd, list);
        dd.parseInfoLoadList(list);
    }

    static boolean throwsWDE(ThrowingRunnable r) {
        try { r.run(); return false; }
        catch (WorldDictionaryException e) { System.out.println("     -> " + e.getMessage()); return true; }
        catch (java.lang.reflect.InvocationTargetException e) {
            boolean ok = e.getCause() instanceof WorldDictionaryException;
            System.out.println("     -> " + e.getCause());
            return ok;
        }
        catch (Throwable t) { System.out.println("     -> unexpected " + t); return false; }
    }
    interface ThrowingRunnable { void run() throws Throwable; }

    public static void main(String[] a) throws Exception {
        fNext = DictionaryData.class.getDeclaredField("nextInfoId");
        fNext.setAccessible(true);

        // Register planner the same way the mod's Main does.
        Class.forName("mirrei.extended_item_ids.Main").getMethod("main", String[].class).invoke(null, (Object) new String[0]);
        Method advice = Class.forName(a[0]).getMethod("enter", Object.class, Object.class);

        // 1. Vanilla reproduces the error near the cap (no advice)
        {
            DictionaryData dd = new DictionaryData(); dd.reset(); setNext(dd, 32760);
            check(throwsWDE(() -> dd.parseInfoLoadList(items("V", 20))), "vanilla throws 'Max item ID' at 32760 + 20");
        }
        // 2. Vanilla range still fits -> untouched
        {
            DictionaryData dd = new DictionaryData(); dd.reset(); setNext(dd, 100);
            patchedParse(dd, items("A", 50), advice);
            check(next(dd) == 150, "fits in vanilla range: counter 100 -> 150 (got " + next(dd) + ")");
            check(dd.getItemInfoFromType("TestMod.A0").registryId == 100, "first ID is 100");
        }
        // 3. Exactly-at-limit batch stays positive (last ID 32766)
        {
            DictionaryData dd = new DictionaryData(); dd.reset(); setNext(dd, 32760);
            patchedParse(dd, items("E", 7), advice);
            check(dd.getItemInfoFromType("TestMod.E6").registryId == 32766, "batch ending at 32766 stays in vanilla range");
        }
        // 4. Overflowing batch fills the vanilla range first, then continues in the extended range
        DictionaryData dd = new DictionaryData(); dd.reset(); setNext(dd, 32760);
        Map<String, ItemInfo> b = items("B", 20);
        patchedParse(dd, b, advice);
        short b0 = dd.getItemInfoFromType("TestMod.B0").registryId;
        short b6 = dd.getItemInfoFromType("TestMod.B6").registryId;
        short b7 = dd.getItemInfoFromType("TestMod.B7").registryId;
        short b19 = dd.getItemInfoFromType("TestMod.B19").registryId;
        check(b0 == 32760 && b6 == 32766, "overflow batch: first 7 get 32760..32766 (got " + b0 + ".." + b6 + ")");
        check(b7 == -32768 && b19 == -32756, "overflow batch: other 13 get -32768..-32756 (got " + b7 + ".." + b19 + ")");
        check(next(dd) == -32755, "counter now -32755 (got " + next(dd) + ")");
        check(dd.getItemInfoFromID((short) -32760) != null
                && "TestMod.B15".equals(dd.getItemTypeFromID((short) -32760)), "lookup by negative ID works");
        check(dd.getItemRegistryID("TestMod.B19") == -32756, "lookup by name returns negative ID");
        check(dd.itemIdToInfoMap.size() == 20 && dd.itemTypeToInfoMap.size() == 20,
                "split batch: exactly 20 registrations, none doubled");

        // 5. Re-running with the same items assigns nothing new
        patchedParse(dd, items("B", 20), advice);
        check(next(dd) == -32755, "already-registered items take no new IDs");

        // 6. Obsolete entries are skipped by both vanilla and our count
        {
            Map<String, ItemInfo> m = items("O", 3);
            for (ItemInfo it : m.values()) it.obsolete = true;
            patchedParse(dd, m, advice);
            check(next(dd) == -32755, "obsolete entries take no IDs");
        }

        // 7. End of extended range: -2 is last usable, -1 never assigned
        {
            DictionaryData d2 = new DictionaryData(); d2.reset(); setNext(d2, -5);
            patchedParse(d2, items("L", 4), advice);
            check(d2.getItemInfoFromType("TestMod.L3").registryId == -2, "last extended ID is -2");
            check(throwsWDE(() -> patchedParse(d2, items("M", 1), advice)), "next item after -2 is refused (would be -1)");
            check(d2.getItemInfoFromType("TestMod.M0") == null, "refused item was not registered");
        }

        // 8. Planner refuses if counter positive but negative IDs already exist (corrupt state)
        {
            DictionaryData d3 = new DictionaryData(); d3.reset(); setNext(d3, 32766);
            ItemInfo ghost = new ItemInfo(); ghost.fullType = "X.Ghost"; ghost.registryId = -500;
            d3.itemIdToInfoMap.put((short) -500, ghost); d3.itemTypeToInfoMap.put("X.Ghost", ghost);
            check(throwsWDE(() -> patchedParse(d3, items("G", 5), advice)), "refuses unexpected negative IDs with positive counter");
        }

        // 9. IDs survive the dictionary's own binary save/load
        {
            ItemInfo src = dd.getItemInfoFromType("TestMod.B15");
            ByteBuffer buf = ByteBuffer.allocate(4096);
            java.util.List<String> mods = new java.util.ArrayList<>(java.util.List.of("TestMod"));
            java.util.List<String> modIds = new java.util.ArrayList<>(java.util.List.of("testmod"));
            src.save(buf, modIds, mods); // vanilla order: (modIds, modules)
            buf.flip();
            ItemInfo dst = new ItemInfo();
            dst.load(buf, 249, modIds, mods);
            check(dst.registryId == src.registryId && dst.registryId < 0,
                    "DictionaryInfo save/load keeps negative ID (" + dst.registryId + ")");
        }

        // 10. Raw short round trip as used by InventoryItem/IsoPlayer/network
        {
            ByteBuffer buf = ByteBuffer.allocate(2);
            buf.putShort((short) -32756).flip();
            short id = buf.getShort();
            check("TestMod.B19".equals(dd.getItemTypeFromID(id)), "putShort/getShort round trip resolves to the item");
        }

        // 11. NEW GAME with a big mod list: everything arrives as one batch (Rasa's case: 34,872)
        {
            DictionaryData d = new DictionaryData(); d.reset();
            int n = 34872;
            int logsBefore = zombie.world.logger.WorldDictionaryLogger.count;
            patchedParse(d, items("N", n), advice);
            check(d.getItemInfoFromType("TestMod.N0").registryId == 0, "new game: first item gets 0");
            check(d.getItemInfoFromType("TestMod.N32766").registryId == 32766, "new game: item 32766 gets 32766");
            check(d.getItemInfoFromType("TestMod.N32767").registryId == -32768, "new game: item 32767 gets -32768");
            short lastId = d.getItemInfoFromType("TestMod.N" + (n - 1)).registryId;
            check(lastId == -32768 + (n - 32767) - 1, "new game: last item gets " + (-32768 + (n - 32767) - 1) + " (got " + lastId + ")");
            check(d.itemIdToInfoMap.size() == n && d.itemTypeToInfoMap.size() == n, "new game: " + n + " unique IDs, nothing doubled");
            boolean allConsistent = true;
            for (ItemInfo it : d.itemTypeToInfoMap.values()) {
                if (d.itemIdToInfoMap.get(it.registryId) != it || !it.isLoaded || it.registryId == -1) { allConsistent = false; break; }
            }
            check(allConsistent, "new game: every item resolves by its ID, is loaded, none uses -1");
            check(zombie.world.logger.WorldDictionaryLogger.count - logsBefore == n,
                    "new game: vanilla logged exactly one registration per item");

            // entities come as a second batch and continue in the extended range
            Map<String, EntityInfo> ents = new LinkedHashMap<>();
            for (int i = 0; i < 50; i++) {
                EntityInfo e = new EntityInfo();
                e.name = "E" + i; e.moduleName = "TestMod"; e.fullType = "TestMod.E" + i; e.modId = "testmod";
                ents.put(e.fullType, e);
            }
            advice.invoke(null, d, ents);
            d.parseInfoLoadList(ents);
            short e0 = d.entityTypeToInfoMap.get("TestMod.E0").registryId;
            check(e0 == lastId + 1, "entity batch continues right after the items (" + e0 + ")");
        }

        // 12. Total capacity: 65,534 fits exactly (last ID -2), 65,535 is refused with nothing registered
        {
            DictionaryData d = new DictionaryData(); d.reset();
            patchedParse(d, items("F", 65534), advice);
            check(d.getItemInfoFromType("TestMod.F65533").registryId == -2, "65,534 items in one batch: last ID is -2");
            DictionaryData d2 = new DictionaryData(); d2.reset();
            check(throwsWDE(() -> patchedParse(d2, items("G", 65535), advice)), "65,535 items in one batch are refused");
            check(d2.itemTypeToInfoMap.isEmpty(), "refused batch registered nothing");
        }

        // 13. Mixed batch across the split: known, obsolete and new entries together
        {
            DictionaryData d = new DictionaryData(); d.reset(); setNext(d, 32700);
            patchedParse(d, items("K", 10), advice); // known items 32700..32709
            Map<String, ItemInfo> mixed = new LinkedHashMap<>();
            mixed.putAll(items("K", 10));                      // already registered
            Map<String, ItemInfo> obs = items("Z", 5);
            for (ItemInfo it : obs.values()) it.obsolete = true;
            mixed.putAll(obs);                                 // obsolete
            mixed.putAll(items("P", 100));                     // 57 fit, 43 spill
            patchedParse(d, mixed, advice);
            check(d.getItemInfoFromType("TestMod.K0").registryId == 32700, "known item keeps its ID");
            check(d.getItemInfoFromType("TestMod.Z0") == null, "obsolete entry not registered");
            check(d.getItemInfoFromType("TestMod.P56").registryId == 32766
                    && d.getItemInfoFromType("TestMod.P57").registryId == -32768
                    && d.getItemInfoFromType("TestMod.P99").registryId == -32726, "new entries fill to 32766, rest from -32768");
            check(d.itemTypeToInfoMap.size() == 110, "110 items registered in total");
        }

        // 14. Old saves made with the previous version: counter already negative, nothing changes
        {
            DictionaryData d = new DictionaryData(); d.reset(); setNext(d, -30000);
            patchedParse(d, items("Q", 10), advice);
            check(d.getItemInfoFromType("TestMod.Q0").registryId == -30000 && next(d) == -29990,
                    "negative counter continues as before");
        }

        System.out.println(fails == 0 ? "\nALL PASSED" : "\n" + fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
