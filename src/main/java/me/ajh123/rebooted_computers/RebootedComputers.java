package me.ajh123.rebooted_computers;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import me.ajh123.rebooted_computers.Platform;

public class RebootedComputers implements ModInitializer {


    @Override
    public void onInitialize() {
        // This code runs as soon as Minecraft is in a mod-load-ready state.
        // However, some things (like resources) may still be uninitialized.
        // Proceed with mild caution.

        Platform.LOGGER.info("Hello Fabric world!");

        //? if !release
        Platform.LOGGER.warn("I'm still a rebooted_computers!");

        //? if fapi: <0.100
        /*Platform.LOGGER.info("Fabric API is old on this version");*/
    }


}