package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.kernel.ConfigGate;
import net.neoforged.fml.event.config.ModConfigEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.neoforge.TessellateNeoForgeConfig;

@Mixin(value=TessellateNeoForgeConfig.class,remap=false)
abstract class ConfigReload {
    @WrapMethod(method="onLoad")
    private static void ahead$config(ModConfigEvent event,Operation<Void> original){
        if(event.getConfig().getSpec()!=TessellateNeoForgeConfig.SPEC)original.call(event);
        else ConfigGate.load(()->original.call(event));
    }
}
