package net.martipops.surf.server;

import net.martipops.surf.SurfMod;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * A replay ghost's body: a plain entity of our own type, moved by Ghosts each server tick. Not a LivingEntity or an
 * Avatar, so other mods' player and humanoid hooks never see it (Cyberware Port casts every Avatar to Player and
 * crashed on the vanilla Mannequin we used before). Never saved, can't be hit, pushed or collided with; drawn on
 * the client by GhostRenderer, with its name tag and glow outline.
 */
public final class GhostEntity extends Entity {
    public static final String NAME = "ghost";
    public static final ResourceKey<EntityType<?>> KEY =
        ResourceKey.create(Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath(SurfMod.ID, NAME));
    /** A player's hull in blocks, so the name tag sits where a player's would. */
    private static final float WIDTH = 0.6f, HEIGHT = 1.8f;
    /** Chunks; ghosts are watched from across a map. */
    private static final int TRACKING_CHUNKS = 16;
    /** Position updates every tick: ghosts move fast and smoothly. */
    private static final int UPDATE_TICKS = 1;

    public GhostEntity(EntityType<? extends GhostEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
        setInvulnerable(true);
        setSilent(true);
    }

    /** The entity type, for the loader to register under {@link #KEY}. */
    public static EntityType<GhostEntity> type() {
        return EntityType.Builder.<GhostEntity>of(GhostEntity::new, MobCategory.MISC)
            .sized(WIDTH, HEIGHT).noSave().noSummon().fireImmune()
            .clientTrackingRange(TRACKING_CHUNKS).updateInterval(UPDATE_TICKS)
            .build(KEY);
    }

    /** The one player this ghost is sent to (its race's owner); null: everyone. */
    java.util.UUID viewer;

    /** Each player sees their own race only: the server never sends this body to anyone else. */
    @Override public boolean broadcastToPlayer(net.minecraft.server.level.ServerPlayer player) {
        return (viewer == null || viewer.equals(player.getUUID())) && super.broadcastToPlayer(player);
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) { return false; }
    @Override protected void readAdditionalSaveData(ValueInput input) {}
    @Override protected void addAdditionalSaveData(ValueOutput output) {}
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean canBeCollidedWith(Entity other) { return false; }
}
