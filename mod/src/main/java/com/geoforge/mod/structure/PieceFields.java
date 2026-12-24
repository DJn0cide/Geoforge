package com.geoforge.mod.structure;

import com.geoforge.mod.Geoforge;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.StructurePiece;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Positions other mods keep in their pieces besides the bounding box. {@code StructurePiece.move} only moves the box, so when
 * StructureHeights moves a structure such a position stays behind: Better Mineshafts' vertical entrance measures the surface from its
 * {@code centerPos} and draws the shaft from the moved box, so it rose by the whole shift (106 blocks seen). This shifts every BlockPos
 * field of piece classes that do not override {@code move} themselves; vanilla pieces are left alone (they move what they own).
 */
final class PieceFields {
    private PieceFields() {}

    private static final String MOVE = FabricLoader.getInstance().getMappingResolver()
            .mapMethodName("intermediary", "net.minecraft.class_3443", "method_14922", "(III)V");
    private static final ConcurrentHashMap<Class<?>, Field[]> FIELDS = new ConcurrentHashMap<>();

    static void shift(StructurePiece p, int dy) {
        Field[] fs = FIELDS.computeIfAbsent(p.getClass(), PieceFields::find);
        for (Field f : fs) {
            try {
                if (f.get(p) instanceof BlockPos pos) f.set(p, pos.immutable().above(dy));
            } catch (ReflectiveOperationException | RuntimeException e) {
                Geoforge.LOG.debug("Geoforge: could not move {}.{}: {}", p.getClass().getName(), f.getName(), e.toString());
            }
        }
    }

    private static Field[] find(Class<?> c) {
        if (c.getName().startsWith("net.minecraft.")) return new Field[0];
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != StructurePiece.class; k = k.getSuperclass()) {
            try {
                k.getDeclaredMethod(MOVE, int.class, int.class, int.class);
                return new Field[0];                                  // moves its own positions
            } catch (NoSuchMethodException ignored) {}
            if (k.getName().startsWith("net.minecraft.")) break;     // vanilla bases keep theirs in step
            for (Field f : k.getDeclaredFields()) {
                int m = f.getModifiers();
                if (Modifier.isStatic(m) || !BlockPos.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    out.add(f);
                } catch (RuntimeException e) {
                    Geoforge.LOG.debug("Geoforge: cannot reach {}.{}", k.getName(), f.getName());
                }
            }
        }
        if (!out.isEmpty()) Geoforge.LOG.info("Geoforge: structure piece {} keeps positions {} - moved with it",
                c.getName(), out.stream().map(Field::getName).toList());
        return out.toArray(new Field[0]);
    }
}
