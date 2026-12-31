package dev.rnr.ahead.kernel.compat;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.patryk3211.powergrid.circuits.editor.CircuitDesignTableBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value=CircuitDesignTableBlockEntity.class,remap=false)
abstract class Circuit {
    @Redirect(method="read",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;registryAccess()Lnet/minecraft/core/RegistryAccess;"))
    private RegistryAccess ahead$registries(Level level, CompoundTag tag, HolderLookup.Provider provider, boolean packet){
        if(level!=null)return level.registryAccess();
        if(provider instanceof RegistryAccess access)return access;
        throw new IllegalStateException("unbound circuit without registry");
    }
}
