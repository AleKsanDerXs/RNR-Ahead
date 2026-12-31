package dev.rnr.ahead.kernel;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;

/** Captured under ShipIslands on the server thread. Consumers never dereference a ship. */
final class ShipClearance {
    // Both the boundary origin and the observed poses must fit the drift box.
    // IslandMotion bounds displacement from the origin by 3 and the rotating hull by its reservation.
    static record Volume(Object id,double x,double y,double z,double drift,int radius) {
        boolean separate(BoundingBox3dc box){
            double dy=Math.max(0,Math.max(y-box.maxY(),box.minY()-y)-1);
            int reach=radius+3;
            if(dy>reach+1e-6)return true;
            double dx=Math.max(0,Math.max(x-box.maxX(),box.minX()-x)-drift);
            double dz=Math.max(0,Math.max(z-box.maxZ(),box.minZ()-z)-drift);
            // Closed bounds and a small rounding margin keep tangencies on the server.
            return dx*dx+dy*dy+dz*dz>reach*reach+1e-6;
        }

        boolean covers(ServerSubLevel ship){
            var now=ship.logicalPose().position();
            var last=ship.lastPose().position();
            var box=ship.boundingBox();
            return id==ship && !ship.isRemoved() && ShipIslands.coversOrigin(ship,this) &&
                   close(now.x(),now.y(),now.z()) &&
                   close(last.x(),last.y(),last.z()) && IslandMotion.hull(radius,now.x(),now.y(),now.z(),
                   box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ());
        }

        boolean close(double a,double b,double c){
            return Math.abs(a-x)<=drift && Math.abs(b-y)<=1 && Math.abs(c-z)<=drift;
        }
    }

    final SubLevelContainer container;
    private final Volume[] volumes;
    private ShipClearance(SubLevelContainer container,Volume[] volumes){
        this.container=container;
        this.volumes=volumes;
    }

    // A distant ship can move farther without consuming this region's clearance.
    // A wider box can only reject more queries, never justify a false exclusion.
    // Optional long-haul trial. This expands both the permitted centre range
    // and the no-query volume. It never relaxes the hull or per-step bounds.
    private static final double MIN_DRIFT=Boolean.getBoolean("rnr.regions.queueTravel")?48:2.5;
    private static double drift(Region region,double x,double z){
        double nearest=2048;
        var sections=region.sections().iterator();
        while(sections.hasNext()){
            long section=sections.nextLong();
            double dx=Math.abs(x-(64.0*RegionSectionPos.x(section)+32));
            double dz=Math.abs(z-(64.0*RegionSectionPos.z(section)+32));
            nearest=Math.min(nearest,Math.max(dx,dz)-32);
        }
        return Math.max(MIN_DRIFT,Math.floor(nearest/2)-20);
    }

    static ShipClearance capture(SubLevelContainer container,Region region){
        var ships=container.getAllSubLevels();
        if(ships.isEmpty() || ships.size()!=container.getLoadedCount())return null;
        var volumes=new Volume[ships.size()];
        for(int i=0;i<volumes.length;i++){
            if(!(ships.get(i) instanceof ServerSubLevel ship))return null;
            var p=ship.logicalPose().position();
            int radius=ShipIslands.reservation(ship);
            if(radius==0)return null;
            var v=new Volume(ship,p.x(),p.y(),p.z(),drift(region,p.x(),p.z()),radius);
            if(!v.covers(ship))return null;
            volumes[i]=v;
        }
        return new ShipClearance(container,volumes);
    }

    boolean current(){
        var ships=container.getAllSubLevels();
        if(ships.size()!=volumes.length || container.getLoadedCount()!=volumes.length)return false;
        for(int i=0;i<volumes.length;i++){
            if(!(ships.get(i) instanceof ServerSubLevel ship) || !volumes[i].covers(ship))return false;
        }
        return true;
    }

    boolean excludes(Object source,BoundingBox3dc b){
        if(source!=container || !(b.minX()<=b.maxX() && b.minY()<=b.maxY() && b.minZ()<=b.maxZ()) ||
            !Double.isFinite(b.minX()+b.minY()+b.minZ()+b.maxX()+b.maxY()+b.maxZ()))return false;
        for(var v:volumes)if(!v.separate(b))return false;
        return true;
    }
}
