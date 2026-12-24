package com.geoforge.mod.mixin;

import com.geoforge.mod.structure.LodStructures;
import com.geoforge.mod.structure.LodTemplates;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.datafixers.DataFixer;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Structure templates are read and updated to today's format outside the map's lock. ModernFix makes that map a cache with four locks, and a template takes
 * 10 to 100 ms the first time: threads stood in line for half of their time, and a chunk could wait for a far-terrain thread of the lowest priority.
 */
@Mixin(StructureTemplateManager.class)
public abstract class TemplateLoadMixin {
    @Shadow @Final private Map<ResourceLocation, Optional<StructureTemplate>> structureRepository;
    @Shadow @Final private HolderGetter<Block> blockLookup;
    @Shadow @Final private DataFixer fixerUpper;
    @Shadow private Optional<StructureTemplate> tryLoad(ResourceLocation id) { throw new AssertionError(); }
    @Unique private final Map<ResourceLocation, FutureTask<Optional<StructureTemplate>>> geoforge$loading = new ConcurrentHashMap<>(), geoforge$loadingFar = new ConcurrentHashMap<>();

    @WrapMethod(method = "get")
    private Optional<StructureTemplate> geoforge$load(ResourceLocation id, Operation<Optional<StructureTemplate>> op) {
        Optional<StructureTemplate> known = structureRepository.get(id);
        if (known != null) return known;
        boolean far = LodStructures.BUILDING.get() != null;
        if (far && (known = LodTemplates.get(id)) != null) return known;
        var loading = far ? geoforge$loadingFar : geoforge$loading;       // apart: the far one is thinned out and must never reach a real chunk
        FutureTask<Optional<StructureTemplate>> mine = new FutureTask<>(() -> tryLoad(id)), other = loading.putIfAbsent(id, mine);
        if (other == null) mine.run();
        try {
            Optional<StructureTemplate> t = (other == null ? mine : other).get();
            if (far) { LodTemplates.put(id, t); return t; }
            Optional<StructureTemplate> first = structureRepository.putIfAbsent(id, t);
            return first != null ? first : t;
        } catch (InterruptedException | ExecutionException e) {
            return op.call(id);                                            // the way it was, with its own error
        } finally { if (other == null) loading.remove(id, mine); }
    }

    /** For LODs only what they look at, read without the detour (a tenth of the time and memory). */
    @WrapMethod(method = "readStructure(Ljava/io/InputStream;)Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;")
    private StructureTemplate geoforge$readFar(InputStream in, Operation<StructureTemplate> op) throws IOException {
        if (LodStructures.BUILDING.get() == null) return op.call(in);
        byte[] file = in.readAllBytes();
        try { return LodTemplates.read(file, blockLookup, fixerUpper); } catch (IOException | RuntimeException e) { return op.call(new ByteArrayInputStream(file)); }
    }

    @Unique private static final String VERSION = "brewinandchewin:data_version", RENAMED = "scarlet_pierog";
    @Unique private static final boolean UPGRADES = FabricLoader.getInstance().isModLoaded("brewinandchewin");

    /**
     * Brewin' and Chewin' takes every template apart and puts it together again to rename one food item, two thirds of the loading time. A template without that
     * item is marked as up to date (100: its CURRENT_VERSION in 4.5.0), which makes the mod leave it as it is.
     */
    @Inject(method = "readStructure(Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;", at = @At("HEAD"))
    private void geoforge$prepare(CompoundTag tag, CallbackInfoReturnable<StructureTemplate> cir) {
        if (LodStructures.BUILDING.get() != null) LodStructures.thin(tag);
        if (UPGRADES && !tag.contains(VERSION) && !geoforge$names(tag)) tag.putInt(VERSION, 100);
    }

    @Unique private static boolean geoforge$names(Tag t) {
        if (t instanceof StringTag s) return s.getAsString().contains(RENAMED);
        if (t instanceof CompoundTag c) { for (String k : c.getAllKeys()) if (geoforge$names(c.get(k))) return true; }
        else if (t instanceof ListTag l && (l.getElementType() == Tag.TAG_COMPOUND || l.getElementType() == Tag.TAG_LIST || l.getElementType() == Tag.TAG_STRING))
            for (Tag e : l) if (geoforge$names(e)) return true;
        return false;
    }
}
