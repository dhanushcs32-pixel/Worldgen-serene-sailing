package com.sereneworldgen.client;

import com.sereneworldgen.SereneOceanWorldgen;
import com.sereneworldgen.datagen.DataGenerators;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterPresetEditorsEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@EventBusSubscriber(modid = SereneOceanWorldgen.MOD_ID, value = Dist.CLIENT)
public final class SereneWorldgenClient {

    private SereneWorldgenClient() {}

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        ModList.get().getModContainerById(SereneOceanWorldgen.MOD_ID).ifPresent(container ->
                container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new));
    }

    @SubscribeEvent
    public static void onRegisterPresetEditors(RegisterPresetEditorsEvent event) {
        event.register(DataGenerators.ENDLESS_OCEAN_PRESET,
                (parent, context) -> new EndlessOceanCustomizeScreen(parent));
    }
}
