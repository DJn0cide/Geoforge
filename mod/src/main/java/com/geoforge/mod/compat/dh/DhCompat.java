package com.geoforge.mod.compat.dh;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Distant Horizons integration. Loaded only when DH is present. Registers {@link GeoDhGenerator} as the world
 * generator override for any server-side overworld that uses the Geoforge chunk generator, so LODs are built
 * straight from the macro model instead of running the full chunk pipeline.
 */
public final class DhCompat {
    private DhCompat() {}

    public static void init() {
        DhApi.events.bind(DhApiLevelLoadEvent.class, new DhApiLevelLoadEvent() {
            @Override
            public void onLevelLoad(DhApiEventParam<EventParam> p) {
                IDhApiLevelWrapper lw = p.value.levelWrapper;
                Object mc = lw.getWrappedMcObject();
                if (!(mc instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) return;
                if (!(sl.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
                var res = DhApi.worldGenOverrides.registerWorldGeneratorOverride(lw, new GeoDhGenerator(lw, gen));
                if (res.success) {
                    Geoforge.LOG.info("Geoforge: Distant Horizons LOD generator registered for {}", lw.getDimensionName());
                    if (Boolean.TRUE.equals(DhApi.Delayed.configs.worldGenerator().enableDistantWorldGeneration().getValue())) LodRebuild.start(sl);
                }
                else Geoforge.LOG.warn("Geoforge: Distant Horizons override refused: {}", res.message);
            }
        });
        Geoforge.LOG.info("Geoforge: Distant Horizons {} detected (API {}.{})", DhApi.getModVersion(), DhApi.getApiMajorVersion(), DhApi.getApiMinorVersion());
    }
}
