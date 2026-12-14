package net.martipops.surf.neoforge;

import net.martipops.surf.SurfMod;
import net.martipops.surf.client.ClientConfig;
import net.martipops.surf.client.SurfClient;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.martipops.surf.client.SettingsScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** The NeoForge client entry point: SurfClient's hooks on NeoForge's events, and the config with its screen. */
@Mod(value = SurfMod.ID, dist = Dist.CLIENT)
public final class SurfNeoForgeClient {
    public SurfNeoForgeClient(IEventBus modBus, ModContainer container) {
        // The player's settings in NeoForge's client config; the Mods list's Config button opens our own screen (as Mod
        // Menu does on Fabric): presets, and the values a server fixes shown locked.
        container.registerConfig(ModConfig.Type.CLIENT, NeoForgeClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new SettingsScreen(parent));
        ClientConfig.saver = NeoForgeClientConfig::save;
        modBus.addListener((ModConfigEvent.Loading e) -> {
            if (e.getConfig().getSpec() == NeoForgeClientConfig.SPEC) NeoForgeClientConfig.apply();
        });
        modBus.addListener((ModConfigEvent.Reloading e) -> {
            if (e.getConfig().getSpec() == NeoForgeClientConfig.SPEC) NeoForgeClientConfig.apply();
        });
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.registerCategory(SurfClient.CATEGORY);
            for (KeyMapping k : SurfClient.KEYS) e.register(k);
        });
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers e) ->
            e.registerEntityRenderer(SurfMod.GHOST.get(), net.martipops.surf.client.GhostRenderer::new));
        modBus.addListener((RegisterGuiLayersEvent e) -> e.registerAboveAll(SurfClient.HUD, (g, dt) -> SurfClient.hud(g)));
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre e) -> SurfClient.frame());
        NeoForge.EVENT_BUS.addListener((SubmitCustomGeometryEvent e) -> SurfClient.submit(e.getSubmitNodeCollector(), e.getPoseStack()));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> SurfClient.tick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> SurfClient.loggedOut());
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent e) -> {
            e.getDispatcher().register(SurfClient.surfcCommand((src, msg) -> src.sendSuccess(() -> msg, false)));
            for (var cmd : SurfClient.<net.minecraft.commands.CommandSourceStack>practiceCommands((src, msg) -> src.sendSuccess(() -> msg, false))) {
                e.getDispatcher().register(cmd);
            }
        });
    }
}
