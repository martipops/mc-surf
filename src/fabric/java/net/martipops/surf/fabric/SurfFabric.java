package net.martipops.surf.fabric;

import java.nio.file.Path;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.martipops.surf.Platform;
import net.martipops.surf.RampToolItem;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Handshake;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.server.SurfCommands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;

/** The Fabric entry point: the item, the packets and the server events, all handled in SurfMod. */
public final class SurfFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        Platform.install(new FabricPlatform());
        // The self-test's stand-in claim (Platform.refusePlacesForSelfTest), in self-test runs only: refuses players'
        // clicks on blocks, as Fabric claim mods refuse placing.
        if (Platform.SELFTEST_RUN) {
            net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                Platform.refusingPlacesForSelfTest() && player instanceof ServerPlayer ? net.minecraft.world.InteractionResult.FAIL
                    : net.minecraft.world.InteractionResult.PASS);
        }
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(SurfMod.ID, SurfMod.RAMP_TOOL_NAME));
        Item tool = Registry.register(BuiltInRegistries.ITEM, key, new RampToolItem(new Item.Properties().setId(key).stacksTo(1)));
        SurfMod.RAMP_TOOL = () -> tool;
        var ghost = Registry.register(BuiltInRegistries.ENTITY_TYPE, net.martipops.surf.server.GhostEntity.KEY,
            net.martipops.surf.server.GhostEntity.type());
        SurfMod.GHOST = () -> ghost;
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(out -> out.accept(tool));
        // The ramp node items (line, arc, spline: they place points, not blocks), and the old node blocks, kept
        // (invisible) so older worlds load.
        java.util.List<Item> nodeItems = new java.util.ArrayList<>();
        java.util.Map<net.martipops.surf.core.gen.Node.Kind, Item> byKind = new java.util.EnumMap<>(net.martipops.surf.core.gen.Node.Kind.class);
        for (net.martipops.surf.core.gen.Node.Kind k : net.martipops.surf.core.gen.Node.Kind.values()) {
            Identifier id = Identifier.fromNamespaceAndPath(SurfMod.ID, net.martipops.surf.NodeBlock.name(k));
            ResourceKey<net.minecraft.world.level.block.Block> bk = ResourceKey.create(Registries.BLOCK, id);
            Registry.register(BuiltInRegistries.BLOCK, bk, new net.martipops.surf.NodeBlock(
                net.martipops.surf.NodeBlock.properties(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of().setId(bk), k), k));
            ResourceKey<Item> ik = ResourceKey.create(Registries.ITEM, id);
            Item item = Registry.register(BuiltInRegistries.ITEM, ik,
                new net.martipops.surf.NodeItem(new Item.Properties().setId(ik).useBlockDescriptionPrefix(), k));
            nodeItems.add(item);
            byKind.put(k, item);
        }
        SurfMod.NODE_ITEMS = byKind::get;
        // The zone items (start, finish, checkpoint, reset), which place zones; the zone blocks of older builds stay
        // registered (invisible) so older worlds load.
        java.util.Map<net.martipops.surf.ZoneBlock.Kind, Item> zoneByKind = new java.util.EnumMap<>(net.martipops.surf.ZoneBlock.Kind.class);
        for (net.martipops.surf.ZoneBlock.Kind k : net.martipops.surf.ZoneBlock.Kind.values()) {
            Identifier id = Identifier.fromNamespaceAndPath(SurfMod.ID, net.martipops.surf.ZoneBlock.name(k));
            ResourceKey<net.minecraft.world.level.block.Block> bk = ResourceKey.create(Registries.BLOCK, id);
            Registry.register(BuiltInRegistries.BLOCK, bk, new net.martipops.surf.ZoneBlock(
                net.martipops.surf.ZoneBlock.properties(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of().setId(bk)), k));
            ResourceKey<Item> ik = ResourceKey.create(Registries.ITEM, id);
            Item item = Registry.register(BuiltInRegistries.ITEM, ik,
                new net.martipops.surf.ZoneItem(new Item.Properties().setId(ik).useBlockDescriptionPrefix(), k));
            nodeItems.add(item);
            zoneByKind.put(k, item);
        }
        SurfMod.ZONE_ITEMS = zoneByKind::get;
        // Surf Scaffold: a block that breaks at once, placeable in the air.
        {
            Identifier id = Identifier.fromNamespaceAndPath(SurfMod.ID, net.martipops.surf.ScaffoldItem.NAME);
            ResourceKey<net.minecraft.world.level.block.Block> bk = ResourceKey.create(Registries.BLOCK, id);
            var block = Registry.register(BuiltInRegistries.BLOCK, bk, new net.minecraft.world.level.block.Block(
                net.martipops.surf.ScaffoldItem.blockProperties(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of().setId(bk))));
            ResourceKey<Item> ik = ResourceKey.create(Registries.ITEM, id);
            nodeItems.add(Registry.register(BuiltInRegistries.ITEM, ik,
                new net.martipops.surf.ScaffoldItem(block, new Item.Properties().setId(ik).useBlockDescriptionPrefix())));
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(out -> nodeItems.forEach(out::accept));
        payloads();
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> SurfCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(SurfMod::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> SurfMod.serverStopping());
        ServerLifecycleEvents.AFTER_SAVE.register((server, flush, force) -> SurfMod.levelSaved());
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> SurfMod.playerArrived(handler.player));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((p, from, to) -> SurfMod.playerArrived(p));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SurfMod.playerLeft(handler.player));
        ServerTickEvents.END_SERVER_TICK.register(SurfMod::serverTick);
        ServerEntityEvents.ALLOW_LOAD.register((e, level, reason, loadedFromDisk) -> !SurfMod.refuseEntity(e));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((e, source, amount) -> !(source.is(DamageTypeTags.IS_FALL) && SurfMod.noFallDamage(e)));
    }

    /**
     * The handshake while configuring (core Handshake): a client is held until it answers the server's hello with
     * the same protocol, and refused if it can't answer (an mc-surf from before the hello, or none) or answers with
     * another. NeoForge's registrar does the same by its version.
     */
    private static void handshake() {
        PayloadTypeRegistry.clientboundConfiguration().register(SurfNet.Hello.TYPE, SurfNet.Hello.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(SurfNet.Hello.TYPE, SurfNet.Hello.CODEC);
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (ServerConfigurationNetworking.canSend(handler, SurfNet.Hello.TYPE)) handler.addTask(new HelloTask());
            else handler.disconnect(Component.literal(Handshake.refusal(SurfMod.PROTOCOL, null)));
        });
        ServerConfigurationNetworking.registerGlobalReceiver(SurfNet.Hello.TYPE, (p, ctx) -> {
            String why = Handshake.refusal(SurfMod.PROTOCOL, p.protocol());
            if (why != null) ctx.responseSender().disconnect(Component.literal(why));
            else ctx.packetListener().completeTask(HelloTask.TYPE);
        });
    }

    /** Sends the server's hello; done when the client answers with the same protocol. */
    private record HelloTask() implements ConfigurationTask {
        static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type(SurfMod.ID + ":hello");

        @Override
        public void start(java.util.function.Consumer<Packet<?>> sender) {
            sender.accept(ServerConfigurationNetworking.createClientboundPacket(new SurfNet.Hello(SurfMod.PROTOCOL)));
        }

        @Override
        public ConfigurationTask.Type type() {
            return TYPE;
        }
    }

    private static void payloads() {
        handshake();
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.Mode.TYPE, SurfNet.Mode.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.Mode.TYPE, SurfNet.Mode.CODEC);
        PayloadTypeRegistry.clientboundPlay().registerLarge(SurfNet.Brushes.TYPE, SurfNet.Brushes.CODEC, SurfMod.MAX_PACKET_BYTES);
        PayloadTypeRegistry.clientboundPlay().registerLarge(SurfNet.DecorMesh.TYPE, SurfNet.DecorMesh.CODEC, SurfMod.MAX_PACKET_BYTES);
        PayloadTypeRegistry.clientboundPlay().registerLarge(SurfNet.Zones.TYPE, SurfNet.Zones.CODEC, SurfMod.MAX_PACKET_BYTES);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.Remove.TYPE, SurfNet.Remove.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.Selection.TYPE, SurfNet.Selection.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.MapList.TYPE, SurfNet.MapList.CODEC);
        PayloadTypeRegistry.clientboundPlay().registerLarge(SurfNet.Board.TYPE, SurfNet.Board.CODEC, SurfMod.MAX_PACKET_BYTES);
        PayloadTypeRegistry.clientboundPlay().registerLarge(SurfNet.Preview.TYPE, SurfNet.Preview.CODEC, SurfMod.MAX_PACKET_BYTES);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.Rules.TYPE, SurfNet.Rules.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.RunControl.TYPE, SurfNet.RunControl.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.Finish.TYPE, SurfNet.Finish.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.RunUpload.TYPE, SurfNet.RunUpload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.RequestMaps.TYPE, SurfNet.RequestMaps.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.Reset.TYPE, SurfNet.Reset.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.NodeInfo.TYPE, SurfNet.NodeInfo.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.NodeQuery.TYPE, SurfNet.NodeQuery.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.NodeEdit.TYPE, SurfNet.NodeEdit.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.NodeQuery.TYPE, (p, ctx) -> net.martipops.surf.server.NodePanel.query(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.NodeEdit.TYPE, (p, ctx) -> net.martipops.surf.server.NodePanel.edit(ctx.player(), p));
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.SegmentEdit.TYPE, SurfNet.SegmentEdit.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.SegmentEdit.TYPE, (p, ctx) -> net.martipops.surf.server.NodePanel.segment(ctx.player(), p));
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.BuildView.TYPE, SurfNet.BuildView.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.ZoneInfo.TYPE, SurfNet.ZoneInfo.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.ZoneQuery.TYPE, SurfNet.ZoneQuery.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.ZoneEdit.TYPE, SurfNet.ZoneEdit.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.ZoneQuery.TYPE, (p, ctx) -> net.martipops.surf.server.ZoneBuilder.query(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.ZoneEdit.TYPE, (p, ctx) -> net.martipops.surf.server.ZoneBuilder.edit(ctx.player(), p));
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.DraftDialog.TYPE, SurfNet.DraftDialog.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SurfNet.DraftResult.TYPE, SurfNet.DraftResult.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.DraftSave.TYPE, SurfNet.DraftSave.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.DraftSave.TYPE, (p, ctx) -> net.martipops.surf.server.DraftSaves.onPacket(ctx.player(), p));
        PayloadTypeRegistry.serverboundPlay().register(SurfNet.Build.TYPE, SurfNet.Build.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.Build.TYPE, (p, ctx) -> net.martipops.surf.server.Builder.action(ctx.player(), p));
        // Handlers run on the server thread.
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.Mode.TYPE, (p, ctx) -> SurfMod.onMode(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.Finish.TYPE, (p, ctx) -> SurfMod.onFinish(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.RunUpload.TYPE, (p, ctx) -> SurfMod.onRunUpload(ctx.player(), p));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.RequestMaps.TYPE, (p, ctx) -> SurfMod.onRequestMaps(ctx.player()));
        ServerPlayNetworking.registerGlobalReceiver(SurfNet.Reset.TYPE, (p, ctx) -> SurfMod.onReset(ctx.player(), p));
    }

    private static final class FabricPlatform extends Platform {
        /**
         * Fabric has no place event: claim and protection mods refuse placing through UseBlockCallback, so it's asked
         * as for a click on the spot's face, and anything but PASS (a mod took or refused the click) places nothing.
         */
        @Override
        public boolean placeByPlayer(ServerPlayer p, net.minecraft.world.InteractionHand hand, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
                                     net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.Direction on) {
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), on, pos, false);
            var said = net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(p, level, hand, hit);
            if (said != net.minecraft.world.InteractionResult.PASS) return false;
            return super.placeByPlayer(p, hand, level, pos, state, on);
        }

        @Override
        public void sendToServer(CustomPacketPayload payload) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(payload);
        }

        @Override
        public void sendToPlayer(ServerPlayer p, CustomPacketPayload payload) {
            ServerPlayNetworking.send(p, payload);
        }

        @Override
        public Path configDir() {
            return FabricLoader.getInstance().getConfigDir();
        }

        @Override
        public String modVersion() {
            return FabricLoader.getInstance().getModContainer(SurfMod.ID).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
        }
    }
}
