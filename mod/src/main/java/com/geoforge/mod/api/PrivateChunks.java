package com.geoforge.mod.api;

import java.util.HashMap;
import java.util.Map;

/**
 * For whoever runs the generator's steps on chunks of its own that never enter the world (Farfield): what the generator notes per chunk place between its steps
 * (SnowModel, TreeMask) then stays with this thread. Else it would take away or replace the notes of a chunk the game is making at the same place.
 */
public final class PrivateChunks {
    private PrivateChunks() {}
    private record Notes(Map<Long, float[]> snow, Map<Long, float[]> trees) {}
    private static final ThreadLocal<Notes> OWN = new ThreadLocal<>();

    /** All the steps of the chunks have to run in here, on this thread. */
    public static void run(Runnable steps) {
        Notes before = OWN.get();
        OWN.set(new Notes(new HashMap<>(), new HashMap<>()));
        try { steps.run(); } finally { if (before == null) OWN.remove(); else OWN.set(before); }
    }

    public static Map<Long, float[]> snow(Map<Long, float[]> game) { Notes n = OWN.get(); return n == null ? game : n.snow; }
    public static Map<Long, float[]> trees(Map<Long, float[]> game) { Notes n = OWN.get(); return n == null ? game : n.trees; }
}
