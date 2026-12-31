package dev.rnr.ahead.kernel;

/** Keep Tessellate's mutable static settings constant for the lifetime of a loaded world. */
public final class ConfigGate {
    private static boolean attached;
    private static volatile boolean changed;

    private ConfigGate(){}

    // Synchronize the original handler with attachment, never with a tick or a region task.
    public static synchronized void load(Runnable apply){
        changed=true;
        if(!attached){
            apply.run();
            changed=false;
        }
    }

    static synchronized void attach(){
        if(attached)throw new IllegalStateException("Tessellate configuration already in use");
        attached=true;
    }

    static boolean changed(){return changed;}

    static synchronized void detach(){attached=false;}
}
