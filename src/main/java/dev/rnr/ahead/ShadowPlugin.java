package dev.rnr.ahead;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Keep the ordinary game bytecode intact when diagnostics are off. */
public final class ShadowPlugin implements IMixinConfigPlugin {
    @Override public boolean shouldApplyMixin(String target, String mixin) {
        if (mixin.endsWith(".FactoryTick") || mixin.endsWith(".FactoryRead"))
            return Boolean.getBoolean("rnrahead.chunks") && Boolean.getBoolean("rnrahead.learn");
        if (mixin.contains(".Terrain") && !Boolean.getBoolean("rnrahead.terrain")) return false;
        return Boolean.getBoolean("rnrahead.shadow");
    }
    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> own, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
