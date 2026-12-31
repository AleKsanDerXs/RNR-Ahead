package dev.rnr.ahead.nearest;

import com.mojang.logging.LogUtils;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

@Mod(value="rnrnearest",dist=Dist.DEDICATED_SERVER)
public final class NearestControl {
    private static final Logger LOG=LogUtils.getLogger();
    private static volatile boolean available;
    private static volatile String reason="waiting for server";
    static volatile Run current;

    static final class Run {
        final boolean audit;
        final LongAdder compared=new LongAdder(),served=new LongAdder(),fallback=new LongAdder();
        Run(boolean audit){this.audit=audit;}
    }

    public NearestControl(){
        NeoForge.EVENT_BUS.addListener(this::starting);
        NeoForge.EVENT_BUS.addListener(this::stopping);
        NeoForge.EVENT_BUS.addListener(this::register);
    }

    private static void verify() throws Exception {
        if(ModList.get().isLoaded("rnrregions") || ModList.get().isLoaded("tessellate"))
            throw new IllegalStateException("standalone profile only");
        Properties expected=new Properties();
        try(var in=NearestControl.class.getResourceAsStream("/rnr-nearest.properties")){
            expected.load(in);
        }
        if(!expected.stringPropertyNames().equals(java.util.Set.of(
                "skein","sable","sable_fast_paths")))
            throw new IllegalStateException("invalid dependency list");
        var hash=MessageDigest.getInstance("SHA-256");
        for(String id:expected.stringPropertyNames()){
            var file=ModList.get().getModFileById(id);
            if(file==null)throw new IllegalStateException("missing "+id);
            try(var stream=new DigestInputStream(Files.newInputStream(file.getFile().getFilePath()),hash)){
                stream.transferTo(OutputStream.nullOutputStream());
            }
            if(!HexFormat.of().formatHex(hash.digest()).equals(expected.getProperty(id)))
                throw new IllegalStateException("unverified "+id);
        }
    }

    private void starting(ServerAboutToStartEvent event){
        current=null;
        available=false;
        try{
            verify();
            available=true;
            reason="off";
            String setting=System.getProperty("rnr.nearest","on");
            if("on".equals(setting) || "audit".equals(setting))select(setting);
            LOG.info("[RNR nearest] {}",status());
        }catch(Exception failure){
            reason="verification failed";
            LOG.error("[RNR nearest] Disabled. Dependency check failed",failure);
        }
    }

    private void stopping(ServerStoppingEvent event){
        LOG.info("[RNR nearest] stopping {}",status());
        synchronized(NearestControl.class){
            available=false;
            current=null;
            reason="stopped";
        }
    }

    static synchronized void fail(Run run,Throwable failure){
        if(current!=run)return;
        current=null;
        available=false;
        reason=failure==null?"player mismatch":"lookup failure";
        LOG.error("[RNR nearest] Disabled until restart. "+reason,failure);
    }

    private static synchronized boolean select(String name){
        if(name.equals("off")){current=null;if(available)reason="off";return true;}
        if(!available)return false;
        current=new Run(name.equals("audit"));
        return true;
    }

    private static String status(){
        Run run=current;
        return run==null?reason:(run.audit?"audit":"on")+" checked="+run.compared.sum()
            +" served="+run.served.sum()+" fallback="+run.fallback.sum();
    }

    private void register(RegisterCommandsEvent event){
        var root=Commands.literal("rnrnearest").requires(s->s.hasPermission(4));
        for(String name:new String[]{"status","on","audit","off"}){
            root.then(Commands.literal(name).executes(ctx->{
                boolean ok=name.equals("status") || select(name);
                var message=Component.literal("RNR nearest "+status());
                if(ok)ctx.getSource().sendSuccess(()->message,false);
                else ctx.getSource().sendFailure(message);
                return ok?1:0;
            }));
        }
        event.getDispatcher().register(root);
    }
}
