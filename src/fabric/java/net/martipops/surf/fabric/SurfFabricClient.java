package net.martipops.surf.fabric;

import java.util.function.Consumer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.martipops.surf.SurfMod;
import net.martipops.surf.client.ClientConfig;
import net.martipops.surf.client.SurfClient;
import net.martipops.surf.core.Handshake;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * The Fabric client entry point: SurfClient's hooks on Fabric's events. The frame hook is a mixin (FrameMixin): Fabric
 * has no event before the camera is set up. The settings are a properties file (FabricClientConfig), with no screen yet.
 */
public final class SurfFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricClientConfig.load();
        ClientConfig.saver = FabricClientConfig::save;
        KeyMapping.Category.register(SurfClient.CATEGORY.id());
        for (KeyMapping k : SurfClient.KEYS) KeyMappingHelper.registerKeyMapping(k);
        FabricCompat.registerRendering();
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> SurfClient.submit(ctx.submitNodeCollector(), ctx.poseStack()));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> SurfClient.tick());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> SurfClient.loggedOut());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> {
            dispatcher.register(SurfClient.surfcCommand((src, msg) -> src.sendFeedback(msg)));
            for (var cmd : SurfClient.<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource>practiceCommands((src, msg) -> src.sendFeedback(msg))) {
                dispatcher.register(cmd);
            }
        });
        handshake();
        // Handlers run on the client thread.
        on(SurfNet.Mode.TYPE, SurfMod.Client::onMode);
        on(SurfNet.Brushes.TYPE, SurfMod.Client::onBrushes);
        on(SurfNet.DecorMesh.TYPE, SurfMod.Client::onDecor);
        on(SurfNet.Remove.TYPE, SurfMod.Client::onRemove);
        on(SurfNet.Zones.TYPE, SurfMod.Client::onZones);
        on(SurfNet.Selection.TYPE, SurfMod.Client::onSelection);
        on(SurfNet.MapList.TYPE, SurfMod.Client::onMapList);
        on(SurfNet.Board.TYPE, SurfMod.Client::onBoard);
        on(SurfNet.Preview.TYPE, SurfMod.Client::onPreview);
        on(SurfNet.Rules.TYPE, SurfMod.Client::onRules);
        on(SurfNet.RunControl.TYPE, SurfMod.Client::onRunControl);
        on(SurfNet.NodeInfo.TYPE, SurfMod.Client::onNodeInfo);
        on(SurfNet.BuildView.TYPE, SurfMod.Client::onBuildView);
        on(SurfNet.ZoneInfo.TYPE, SurfMod.Client::onZoneInfo);
        on(SurfNet.DraftDialog.TYPE, SurfMod.Client::onDraftDialog);
        on(SurfNet.DraftResult.TYPE, SurfMod.Client::onDraftResult);
    }

    /** The server's protocol, from its hello while configuring (null until then, and on a server without one). */
    private static volatile String serverProtocol;

    /**
     * The client's half of the handshake (core Handshake, SurfFabric.handshake): answer the server's hello with this
     * protocol, and leave a server on another one. A server from before the hello never sends one: its first surf
     * payload is refused (on, below).
     */
    private static void handshake() {
        ClientConfigurationNetworking.registerGlobalReceiver(SurfNet.Hello.TYPE, (p, ctx) -> {
            serverProtocol = p.protocol();
            String why = Handshake.refusal(p.protocol(), SurfMod.PROTOCOL);
            if (why != null) ctx.responseSender().disconnect(Component.literal(why));
            else ctx.responseSender().sendPacket(new SurfNet.Hello(SurfMod.PROTOCOL));
        });
        ClientConfigurationConnectionEvents.DISCONNECT.register((handler, mc) -> serverProtocol = null);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> serverProtocol = null);
    }

    /** A surf payload's handler, run only from a server that said the same protocol (else it's left, unread). */
    private static <T extends CustomPacketPayload> void on(CustomPacketPayload.Type<T> type, Consumer<T> handler) {
        ClientPlayNetworking.registerGlobalReceiver(type, (p, ctx) -> {
            String why = Handshake.refusal(serverProtocol, SurfMod.PROTOCOL);
            if (why == null) handler.accept(p);
            else ctx.responseSender().disconnect(Component.literal(why));
        });
    }
}
