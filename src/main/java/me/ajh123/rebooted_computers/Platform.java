package me.ajh123.rebooted_computers;

import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Platform {
    public static final String MOD_ID = "rebooted_computers";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String MOD_VERSION = /*$ mod_version*/ "0.1.0";
    public static final String MINECRAFT_VERSION = /*$ minecraft*/ "1.21.9";

    /**
     * Adapts to the {@link ResourceLocation} changes introduced in 1.21.
     */
    public static ResourceLocation loc(String namespace, String path) {
        //? if <1.21 {
        /*return new ResourceLocation(namespace, path);
         *///?} else
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }

    public static ResourceLocation modLoc(String path) {
        return loc(MOD_ID, path);
    }
}
