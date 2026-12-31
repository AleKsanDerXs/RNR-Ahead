package dev.rnr.ahead.kernel;

/** One chunk of read/write margin for scheduled fluids. Never infer ownership from adjacency. */
public final class FluidBorder {
    private FluidBorder(){}

    @FunctionalInterface
    public interface Owner { boolean owns(int x,int z); }

    static boolean interior(int x,int z,Owner owner){
        for(int dx=-1;dx<=1;dx++)
            for(int dz=-1;dz<=1;dz++)
                if(!owner.owns(x+dx,z+dz))return false;
        return true;
    }
}
