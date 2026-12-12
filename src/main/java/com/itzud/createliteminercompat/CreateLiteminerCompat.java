package com.itzud.createliteminercompat;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(CreateLiteminerCompat.MODID)
public final class CreateLiteminerCompat {
    public static final String MODID = "createliteminercompat";

    public CreateLiteminerCompat(IEventBus modEventBus, ModContainer modContainer) {
        // HIGHEST: take over wrench clicks before Create or other mods react to the origin block.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, LiteminerCreateHandler::onWrenchRightClickBlock);
        // HIGH: run before Create's own manual application handler (NORMAL), while the
        // clicked block is still untransformed, so the origin recipe can be detected.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, LiteminerCreateHandler::onManualApplicationRightClickBlock);
    }
}
