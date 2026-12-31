package dev.rnr.ahead.kernel;

// No game classes or world input. Run against the exact release JAR in a separate JVM.
public final class ShipEnvelopeCheck {
    static void check(boolean pass) {
        if(!pass) throw new AssertionError("incorrect island ownership");
    }

    public static void main(String[] args) {
        int tested=0;
        for(double half:new double[]{1,8,16,32,48,64,96,128,160,180.1}){
            double r=Math.sqrt(half*half+2);
            int radius=IslandMotion.reserve(0,0,0,-half,-1,-1,half,1,1);
            check(radius>=r*Math.sqrt(3) && radius<=384);
            check(IslandMotion.hull(radius,0,0,0,-r,-r,-r,r,r,r));
            check(!IslandMotion.hull(radius,0,0,0,-radius,-1,-1,radius,1,1));
            var storage=new IslandBounds(0,0,100000,100000,16,radius);
            for(int sign:new int[]{-1,1}){
                var route=IslandMotion.start(storage,sign*8,-8);
                for(int n=0;n<=320;n++){
                    int p=sign*(8+n),last=p-sign;
                    route=route.advance(p,-8,last,-8,(sx,sz)->true);
                    check(route!=null && route.live().radius()==radius);
                    var b=route.live();
                    check(!b.clear(p-radius-64,-8,p+radius+64,-8));
                    check(!b.clear(p+radius+64,-8,p+radius+64,-8));
                    check(!b.clear(p-radius-64,-8,p-radius-64,-8));
                    check(!b.clear(b.x()+b.buffer(),-8,b.x()+b.buffer(),-8));
                    check(b.clear(b.x()+b.buffer()+1,-8,b.x()+b.buffer()+1,-8));
                    check(route.local(25000,25000,2));
                    tested++;
                }
            }
        }
        var storage=new IslandBounds(0,0,100000,100000,16,128);
        int held=0;
        for(int x=-120;x<=120;x+=16){
            var route=IslandMotion.start(storage,x,8);
            var next=route.advance(x+13,8,x+12,8,(sx,sz)->false);
            check(next!=null);
            if(next.pending()!=null){
                check(next.live()==route.live());
                var resumed=next.advance(x+14,8,x+13,8,(sx,sz)->true);
                check(resumed!=null && resumed.live().equals(next.pending()));
                held++;
            }
        }
        check(held>0 && IslandMotion.step(3,0,0) && !IslandMotion.step(3.01,0,0));
        check(!IslandMotion.hull(384,0,0,0,-385,-1,-1,385,1,1));
        check(!IslandMotion.hull(384,0,0,0,Double.NaN,0,0,1,1,1));
        check(!IslandMotion.hull(384,0,0,0,1,0,0,0,1,1));
        System.out.println("SHIP-ENVELOPE PASS positions="+tested+" blocked="+held);
    }
}
