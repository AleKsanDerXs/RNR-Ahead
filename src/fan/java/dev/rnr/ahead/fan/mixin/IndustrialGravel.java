package dev.rnr.ahead.fan.mixin;

import java.util.List;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.kinetics.fan.processing.AllFanProcessingTypes;
import com.simibubi.create.content.kinetics.fan.processing.FanProcessingType;
import dev.lopyluna.dndesires.content.blocks.kinetics.industrial_fan.IndustrialAirCurrent;
import dev.rnr.ahead.fan.FanPiles;
import me.frankv.staaaaaaaaaaaack.Stxck;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=IndustrialAirCurrent.class,remap=false)
abstract class IndustrialGravel {
    @WrapOperation(method="applyProcessing(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/level/Level;Lcom/simibubi/create/content/kinetics/fan/processing/FanProcessingType;)Z",
        at=@At(value="INVOKE",target="Lcom/simibubi/create/content/kinetics/fan/processing/FanProcessingType;process(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)Ljava/util/List;"),
        require=1,allow=1)
    private static List<ItemStack> ahead$wash(FanProcessingType type, ItemStack input, Level level,
            Operation<List<ItemStack>> original, @Local(argsOnly=true) ItemEntity entity) {
        if (!FanPiles.enabled() || type != AllFanProcessingTypes.SPLASHING || !input.is(Items.GRAVEL)
                || level.isClientSide()) return original.call(type,input,level);
        int extra = Stxck.getExtraItemCount(entity);
        if (extra == 0) return original.call(type,input,level);
        // Refuse corrupt counts without consuming the item or turning the hidden gravel into output.
        if (extra < 0 || extra > 1_000_000 - input.getCount()) return null;
        var result = original.call(type,input.copyWithCount(input.getCount()+extra),level);
        // null means unchanged. An empty list consumes the input without yielding an item.
        if (result != null) Stxck.setExtraItemCount(entity,0);
        return result;
    }
}
