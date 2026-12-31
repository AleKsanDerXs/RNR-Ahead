package dev.rnr.ahead.kernel;

/** Horizontal extent of the swept pivot, including rotation and a two-chunk margin. */
final class ShipSweep {
    private ShipSweep(){}

    static boolean clear(double x0,double z0,double x1,double z1,
                         double lastX,double lastZ,double nowX,double nowZ,double radius){
        if(!Double.isFinite(radius) || radius<0 || !Double.isFinite(lastX+lastZ+nowX+nowZ)
                || !(x0<=x1 && z0<=z1))return false;
        double guard=radius+32;
        return x1<Math.min(lastX,nowX)-guard || x0>Math.max(lastX,nowX)+guard
            || z1<Math.min(lastZ,nowZ)-guard || z0>Math.max(lastZ,nowZ)+guard;
    }
}
