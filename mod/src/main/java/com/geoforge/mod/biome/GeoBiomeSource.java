package com.geoforge.mod.biome;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.world.GeoCodecs;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Biome source driven by the macro model. The world model is attached by the chunk generator once the
 * effective seed is known; queries before that return the fallback biome.
 */
public final class GeoBiomeSource extends BiomeSource {
    public static final MapCodec<GeoBiomeSource> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(s -> s.candidates),
            GeoCodecs.SETTINGS.fieldOf("settings").forGetter(s -> s.settings)
    ).apply(i, GeoBiomeSource::new));

    final HolderSet<Biome> candidates;
    final GeoSettings settings;
    private volatile Supplier<WorldModel> modelSupplier;
    private volatile BiomePicker picker;
    private volatile BiomeTable pickerTable;

    public GeoBiomeSource(HolderSet<Biome> candidates, GeoSettings settings) {
        this.candidates = candidates;
        this.settings = settings;
    }

    public void attach(Supplier<WorldModel> model) { this.modelSupplier = model; }

    @Override
    protected MapCodec<? extends BiomeSource> codec() { return CODEC; }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return candidates.stream();
    }

    public BiomePicker picker() {
        BiomeTable t = BiomeTable.get();
        BiomePicker p = picker;
        if (p == null || pickerTable != t) {
            synchronized (this) {
                if (picker == null || pickerTable != t) {
                    picker = new BiomePicker(t, candidates);
                    pickerTable = t;
                }
                p = picker;
            }
        }
        return p;
    }

    /** Per-thread scratch. */
    private static final class Scratch {
        WorldModel model;
        ColumnSampler sampler;
        BiomeClassifier classifier;
        final BiomeClassifier.Result result = new BiomeClassifier.Result();
    }

    private final ThreadLocal<Scratch> scratch = ThreadLocal.withInitial(Scratch::new);

    Scratch scratch(WorldModel m) {
        Scratch s = scratch.get();
        if (s.model != m) {
            s.model = m;
            s.sampler = new ColumnSampler(m, -944, 1568);
            s.sampler.noErosion = true;   // biome queries do not need the fine erosion detail (it would build tiles everywhere)
            s.classifier = new BiomeClassifier(m);
        }
        return s;
    }

    @Override
    public Holder<Biome> getNoiseBiome(int qx, int qy, int qz, Climate.Sampler sampler) {
        Supplier<WorldModel> ms = modelSupplier;
        BiomePicker p = picker();
        if (ms == null) return p.holder(net.minecraft.world.level.biome.Biomes.PLAINS);
        WorldModel m = ms.get();
        Scratch s = scratch(m);
        int gx = qx << 2, gz = qz << 2, y = qy << 2;
        s.sampler.prepare(gx, gz, 1, 1);
        return resolve(m, s.sampler, s.classifier, s.result, p, 0, gx, y, gz);
    }

    /** Biome for column index {@code idx} of a prepared sampler, at block y. */
    public Holder<Biome> resolve(WorldModel m, ColumnSampler cs, BiomeClassifier cl, BiomeClassifier.Result r,
                                 BiomePicker p, int idx, int gx, int y, int gz) {
        int surf = cs.surfaceY[idx];
        cl.classify(gx, gz, surf, cs.kind[idx], r);
        cl.riparian(gx, gz, surf, cs.riverDist[idx], cs.riverRise[idx], cs.riverWidth[idx], r);
        cl.landscape(gx, gz, cs.topo[idx], cs.slope[idx], r);
        BiomeClassifier.special(cs.special[idx], r);
        r.aspect = cs.aspect[idx];
        if (y < surf - 16) {
            int datum = cs.datumY(gx, gz);
            double temp = m.l0.seaTemperature(m.toMapX(gx), m.toMapZ(gz));
            Holder<Biome> cave = p.cave(m.settings.seed(), gx, y, gz, datum - y, temp, r.hum);
            if (cave != null) return cave;
        }
        return p.pick(r);
    }

    /** Fast per-chunk biome classification for the surface (used by the generator). */
    public Holder<Biome> surface(WorldModel m, ColumnSampler cs, int idx, int gx, int gz) {
        Scratch s = scratch(m);
        s.classifier.classify(gx, gz, cs.surfaceY[idx], cs.kind[idx], s.result);
        s.classifier.riparian(gx, gz, cs.surfaceY[idx], cs.riverDist[idx], cs.riverRise[idx], cs.riverWidth[idx], s.result);
        s.classifier.landscape(gx, gz, cs.topo[idx], cs.slope[idx], s.result);
        BiomeClassifier.special(cs.special[idx], s.result);
        s.result.aspect = cs.aspect[idx];
        return picker().pick(s.result);
    }

    public BiomeClassifier classifier(WorldModel m) { return scratch(m).classifier; }
}
