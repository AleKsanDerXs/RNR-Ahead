package dev.rnr.ahead.fan;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;

/** Server only. A switch affects new operations, never a partially processed pile. */
@Mod(value="rnr_fan_piles",dist=Dist.DEDICATED_SERVER)
public final class FanPiles {
    private static volatile boolean enabled = Boolean.getBoolean("rnr.fanPiles.enabled");

    public static boolean enabled() { return enabled; }
    public static void setEnabled(boolean value) { enabled = value; }
}
