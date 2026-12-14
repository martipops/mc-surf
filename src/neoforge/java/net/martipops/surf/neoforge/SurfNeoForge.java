package net.martipops.surf.neoforge;

import java.nio.file.Path;
import net.martipops.surf.Platform;
import net.martipops.surf.RampToolItem;
import net.martipops.surf.SurfMod;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.server.SurfCommands;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** The NeoForge entry point: the item, the packets and the server events, all handled in SurfMod. */
@Mod(SurfMod.ID)
public final class SurfNeoForge {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SurfMod.ID);
    private static final DeferredItem<Item> RAMP_TOOL = ITEMS.registerItem(SurfMod.RAMP_TOOL_NAME, RampToolItem::new, p -> p.stacksTo(1));
    private static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITIES =
        DeferredRegister.create(net.minecraft.core.registries.Registries.ENTITY_TYPE, SurfMod.ID);
    private static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.EntityType<?>,
        net.minecraft.world.entity.EntityType<net.martipops.surf.server.GhostEntity>> GHOST =
        ENTITIES.register(net.martipops.surf.server.GhostEntity.NAME, net.martipops.surf.server.GhostEntity::type);

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(SurfMod.ID);
    /** The old ramp node blocks, kept (invisible) so older worlds load. */
    private static final java.util.List<net.neoforged.neoforge.registries.DeferredBlock<net.martipops.surf.NodeBlock>> NODE_BLOCKS =
        java.util.Arrays.stream(net.martipops.surf.core.gen.Node.Kind.values()).map(k ->
            BLOCKS.registerBlock(net.martipops.surf.NodeBlock.name(k), p -> new net.martipops.surf.NodeBlock(p, k),
                p -> net.martipops.surf.NodeBlock.properties(p, k))).toList();
    /** The ramp node items (line, arc, spline): they place points, not blocks. In Node.Kind order. */
    private static final java.util.List<DeferredItem<net.martipops.surf.NodeItem>> NODE_ITEMS =
        java.util.Arrays.stream(net.martipops.surf.core.gen.Node.Kind.values()).map(k -> ITEMS.registerItem(
            net.martipops.surf.NodeBlock.name(k), p -> new net.martipops.surf.NodeItem(p, k), p -> p.useBlockDescriptionPrefix())).toList();
    /** The zone blocks of older builds, kept (invisible) so older worlds load. */
    private static final java.util.List<net.neoforged.neoforge.registries.DeferredBlock<net.martipops.surf.ZoneBlock>> ZONE_BLOCKS =
        java.util.Arrays.stream(net.martipops.surf.ZoneBlock.Kind.values()).map(k ->
            BLOCKS.registerBlock(net.martipops.surf.ZoneBlock.name(k), p -> new net.martipops.surf.ZoneBlock(p, k),
                net.martipops.surf.ZoneBlock::properties)).toList();
    /** The zone items (start, finish, checkpoint, reset): they place zones, not blocks. In ZoneBlock.Kind order. */
    private static final java.util.List<DeferredItem<net.martipops.surf.ZoneItem>> ZONE_ITEMS =
        java.util.Arrays.stream(net.martipops.surf.ZoneBlock.Kind.values()).map(k -> ITEMS.registerItem(
            net.martipops.surf.ZoneBlock.name(k), p -> new net.martipops.surf.ZoneItem(p, k), p -> p.useBlockDescriptionPrefix())).toList();

    /** Surf Scaffold: a block that breaks at once, placeable in the air. */
    private static final net.neoforged.neoforge.registries.DeferredBlock<net.minecraft.world.level.block.Block> SCAFFOLD_BLOCK =
        BLOCKS.registerBlock(net.martipops.surf.ScaffoldItem.NAME, net.minecraft.world.level.block.Block::new, net.martipops.surf.ScaffoldItem::blockProperties);
    private static final DeferredItem<net.martipops.surf.ScaffoldItem> SCAFFOLD = ITEMS.registerItem(net.martipops.surf.ScaffoldItem.NAME,
        p -> new net.martipops.surf.ScaffoldItem(SCAFFOLD_BLOCK.get(), p), p -> p.useBlockDescriptionPrefix());

    public SurfNeoForge(IEventBus modBus) {
        Platform.install(new NeoForgePlatform());
        SurfMod.RAMP_TOOL = RAMP_TOOL;
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        SurfMod.GHOST = GHOST;
        SurfMod.NODE_ITEMS = k -> NODE_ITEMS.get(k.ordinal()).get();
        SurfMod.ZONE_ITEMS = k -> ZONE_ITEMS.get(k.ordinal()).get();
        ENTITIES.register(modBus);
        modBus.addListener(SurfNeoForge::payloads);
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) e.accept(RAMP_TOOL.get());
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) NODE_ITEMS.forEach(i -> e.accept(i.get()));
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) ZONE_ITEMS.forEach(i -> e.accept(i.get()));
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) e.accept(SCAFFOLD.get());
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> SurfCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> SurfMod.serverStarted(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> SurfMod.serverStopping());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Save e) -> SurfMod.levelSaved());
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) SurfMod.playerArrived(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) SurfMod.playerArrived(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) SurfMod.playerLeft(p);
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> SurfMod.serverTick(e.getServer()));
        NeoForge.EVENT_BUS.addListener((EntityJoinLevelEvent e) -> {
            if (SurfMod.refuseEntity(e.getEntity())) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((LivingFallEvent e) -> {
            if (SurfMod.noFallDamage(e.getEntity())) e.setCanceled(true);
        });
    }

    private static void payloads(RegisterPayloadHandlersEvent e) {
        PayloadRegistrar r = e.registrar(SurfMod.PROTOCOL);
        r.playBidirectional(SurfNet.Mode.TYPE, SurfNet.Mode.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) SurfMod.onMode(sp, p);
        }, (p, ctx) -> SurfMod.Client.onMode(p));
        r.playToClient(SurfNet.Brushes.TYPE, SurfNet.Brushes.CODEC, (p, ctx) -> SurfMod.Client.onBrushes(p));
        r.playToClient(SurfNet.DecorMesh.TYPE, SurfNet.DecorMesh.CODEC, (p, ctx) -> SurfMod.Client.onDecor(p));
        r.playToClient(SurfNet.Remove.TYPE, SurfNet.Remove.CODEC, (p, ctx) -> SurfMod.Client.onRemove(p));
        r.playToClient(SurfNet.Zones.TYPE, SurfNet.Zones.CODEC, (p, ctx) -> SurfMod.Client.onZones(p));
        r.playToClient(SurfNet.Selection.TYPE, SurfNet.Selection.CODEC, (p, ctx) -> SurfMod.Client.onSelection(p));
        r.playToClient(SurfNet.MapList.TYPE, SurfNet.MapList.CODEC, (p, ctx) -> SurfMod.Client.onMapList(p));
        r.playToClient(SurfNet.Board.TYPE, SurfNet.Board.CODEC, (p, ctx) -> SurfMod.Client.onBoard(p));
        r.playToClient(SurfNet.Preview.TYPE, SurfNet.Preview.CODEC, (p, ctx) -> SurfMod.Client.onPreview(p));
        r.playToClient(SurfNet.Rules.TYPE, SurfNet.Rules.CODEC, (p, ctx) -> SurfMod.Client.onRules(p));
        r.playToClient(SurfNet.RunControl.TYPE, SurfNet.RunControl.CODEC, (p, ctx) -> SurfMod.Client.onRunControl(p));
        r.playToServer(SurfNet.Finish.TYPE, SurfNet.Finish.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) SurfMod.onFinish(sp, p);
        });
        r.playToServer(SurfNet.RunUpload.TYPE, SurfNet.RunUpload.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) SurfMod.onRunUpload(sp, p);
        });
        r.playToServer(SurfNet.RequestMaps.TYPE, SurfNet.RequestMaps.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) SurfMod.onRequestMaps(sp);
        });
        r.playToServer(SurfNet.Reset.TYPE, SurfNet.Reset.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) SurfMod.onReset(sp, p);
        });
        r.playToClient(SurfNet.NodeInfo.TYPE, SurfNet.NodeInfo.CODEC, (p, ctx) -> SurfMod.Client.onNodeInfo(p));
        r.playToServer(SurfNet.NodeQuery.TYPE, SurfNet.NodeQuery.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.NodePanel.query(sp, p);
        });
        r.playToServer(SurfNet.NodeEdit.TYPE, SurfNet.NodeEdit.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.NodePanel.edit(sp, p);
        });
        r.playToServer(SurfNet.SegmentEdit.TYPE, SurfNet.SegmentEdit.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.NodePanel.segment(sp, p);
        });
        r.playToClient(SurfNet.BuildView.TYPE, SurfNet.BuildView.CODEC, (p, ctx) -> SurfMod.Client.onBuildView(p));
        r.playToClient(SurfNet.ZoneInfo.TYPE, SurfNet.ZoneInfo.CODEC, (p, ctx) -> SurfMod.Client.onZoneInfo(p));
        r.playToServer(SurfNet.ZoneQuery.TYPE, SurfNet.ZoneQuery.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.ZoneBuilder.query(sp, p);
        });
        r.playToServer(SurfNet.ZoneEdit.TYPE, SurfNet.ZoneEdit.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.ZoneBuilder.edit(sp, p);
        });
        r.playToServer(SurfNet.Build.TYPE, SurfNet.Build.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) net.martipops.surf.server.Builder.action(sp, p);
        });
    }

    private static final class NeoForgePlatform extends Platform {
        @Override
        public void sendToServer(CustomPacketPayload payload) {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
        }

        @Override
        public void sendToPlayer(ServerPlayer p, CustomPacketPayload payload) {
            PacketDistributor.sendToPlayer(p, payload);
        }

        @Override
        public Path configDir() {
            return FMLPaths.CONFIGDIR.get();
        }
    }
}
