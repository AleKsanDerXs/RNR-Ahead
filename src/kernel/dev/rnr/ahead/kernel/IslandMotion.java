package dev.rnr.ahead.kernel;

// The server publishes a route only at a tick boundary. Pending sections stop receiving
// new worker claims while the previous task finishes under the old protection.
record IslandMotion(IslandBounds live,IslandBounds pending) {
    interface Idle { boolean test(int sx,int sz); }

    static IslandMotion start(IslandBounds storage,double x,double z){
        return new IslandMotion(new IslandBounds(center(x),center(z),
            storage.plotX(),storage.plotZ(),storage.side()),null);
    }

    private static long center(double axis){return (long)Math.floor(axis/16)*16+8;}

    boolean local(int sx,int sz,int shift){
        return live.local(sx,sz,shift) || pending!=null && pending.local(sx,sz,shift);
    }

    static boolean step(double dx,double dy,double dz){
        return dx*dx+dy*dy+dz*dz<=9;
    }

    // Enclose every intermediate rotation of the rigid hull in a sphere of radius 16.
    static boolean hull(double x,double y,double z,double x0,double y0,double z0,double x1,double y1,double z1){
        double dx=Math.max(x-x0,x1-x), dy=Math.max(y-y0,y1-y), dz=Math.max(z-z0,z1-z);
        return x0<=x1 && y0<=y1 && z0<=z1 && dx*dx+dy*dy+dz*dz<=256;
    }

    private static boolean fits(IslandBounds b,double x,double z,double lastX,double lastZ){
        return b.holds(Math.min(x,lastX)-16,Math.min(z,lastZ)-16,Math.max(x,lastX)+16,Math.max(z,lastZ)+16);
    }

    boolean contains(double x,double z,double lastX,double lastZ){
        return fits(live,x,z,lastX,lastZ);
    }

    private static int shift(double d){return d<=-12?-16:d>=12?16:0;}

    IslandMotion advance(double x,double z,double lastX,double lastZ,Idle idle){
        if(!contains(x,z,lastX,lastZ))return null;
        int dx=shift(x-live.x()), dz=shift(z-live.z());
        if(dx==0 && dz==0)return pending==null?this:new IslandMotion(live,null);
        var next=new IslandBounds(live.x()+dx,live.z()+dz,live.plotX(),live.plotZ(),live.side());
        if(!fits(next,x,z,lastX,lastZ))return null;
        // A section ending exactly at the buffer also belongs to the protected area.
        int r=IslandBounds.BUFFER;
        for(int sx=(int)Math.floorDiv(next.x()-r-1,64);sx<=Math.floorDiv(next.x()+r,64);sx++)
            for(int sz=(int)Math.floorDiv(next.z()-r-1,64);sz<=Math.floorDiv(next.z()+r,64);sz++)
                if(!live.local(sx,sz,2) && next.local(sx,sz,2) && !idle.test(sx,sz))
                    return next.equals(pending)?this:new IslandMotion(live,next);
        return new IslandMotion(next,null);
    }
}
