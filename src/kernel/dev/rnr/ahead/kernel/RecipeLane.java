package dev.rnr.ahead.kernel;

import net.minecraft.world.item.crafting.RecipeManager;

/** One slot per recipe manager and worker, never shared with the main-thread Polymorph field. */
public interface RecipeLane {
    ThreadLocal<Object> ahead$recipes();

    static ThreadLocal<Object> slot(RecipeManager manager){
        return ((RecipeLane)(Object)manager).ahead$recipes();
    }
}
