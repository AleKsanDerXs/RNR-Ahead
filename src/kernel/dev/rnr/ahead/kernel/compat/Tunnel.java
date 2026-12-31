package dev.rnr.ahead.kernel.compat;

import com.simibubi.create.content.logistics.tunnel.BrassTunnelBlockEntity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(value=BrassTunnelBlockEntity.class,remap=false)
abstract class Tunnel {
    @Unique private static final ThreadLocal<Map<?,?>> ahead$amounts=new ThreadLocal<>();
    @Unique private static final ThreadLocal<Set<?>> ahead$blocked=new ThreadLocal<>();

    // Create 6.0.10 uses two static scratch collections. Each distribution needs
    // both isolated, including a re-entrant item handler on the very same thread.
    @WrapMethod(method="distribute")
    private void ahead$distribute(List<?> outputs,Operation<Void> original){
        Map<?,?> upper=ahead$amounts.get();
        Set<?> blocked=ahead$blocked.get();
        try {
            ahead$amounts.set(new IdentityHashMap<>());
            ahead$blocked.set(new HashSet<>());
            original.call(outputs);
        } finally {
            if(upper==null){ahead$amounts.remove();ahead$blocked.remove();}
            else{ahead$amounts.set(upper);ahead$blocked.set(blocked);}
        }
    }

    @Redirect(method="distribute",require=5,allow=5,at=@At(value="FIELD",
        target="Lcom/simibubi/create/content/logistics/tunnel/BrassTunnelBlockEntity;distributed:Ljava/util/Map;"))
    private Map<?,?> ahead$distributed(){return ahead$amounts.get();}

    @Redirect(method="distribute",require=4,allow=4,at=@At(value="FIELD",
        target="Lcom/simibubi/create/content/logistics/tunnel/BrassTunnelBlockEntity;full:Ljava/util/Set;"))
    private Set<?> ahead$full(){return ahead$blocked.get();}
}
