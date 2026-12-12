package com.itzud.createliteminercompat;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;

@Mod(CreateLiteminerCompat.MODID)
public final class CreateLiteminerCompat {
    public static final String MODID = "createliteminercompat";

    public CreateLiteminerCompat() {
        // HIGHEST: take over wrench clicks before Create or other mods react to the origin block.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LiteminerCreateHandler::onWrenchRightClickBlock);
        // HIGH: run before Create's own manual application handler (NORMAL), while the
        // clicked block is still untransformed, so the origin recipe can be detected.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGH, LiteminerCreateHandler::onManualApplicationRightClickBlock);
    }
}
