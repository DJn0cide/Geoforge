package com.geoforge.mod.mixin.dh;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** The Distant Horizons mixins apply only when Distant Horizons is installed. */
public final class DhMixinPlugin implements IMixinConfigPlugin {
    private static final boolean DH = FabricLoader.getInstance().isModLoaded("distanthorizons");
    @Override public boolean shouldApplyMixin(String target, String mixin) { return DH; }
    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String t, ClassNode n, String m, IMixinInfo i) {}
    @Override public void postApply(String t, ClassNode n, String m, IMixinInfo i) {}
}
