package net.martipops.surf.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.martipops.surf.server.GhostEntity;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;

/**
 * Draws a {@link GhostEntity}: a player-shaped figure from our own model (not HumanoidModel or PlayerModel, so
 * other mods' hooks on those never run for it), translucent and full-bright so it reads as a ghost with or without
 * shaders. The base renderer adds the name tag; the glow outline comes from the entity's glowing tag through the
 * model submission's outline colour.
 */
public final class GhostRenderer extends EntityRenderer<GhostEntity, GhostRenderer.State> {
    /** The default player skin's layout: the figure uses its texture. */
    private static final int SKIN_SIZE = 64;
    /** ARGB tint: white, about 70% opaque. */
    private static final int TINT = 0xB4FFFFFF;
    /** Vanilla's humanoid model sits this far below its origin once flipped (LivingEntityRenderer's offset). */
    private static final double MODEL_DROP = 1.501;
    private static final float HALF_TURN = 180f;
    /** Arms held a little out from the body, in radians. */
    private static final float ARM_SPREAD = 0.1f;

    public static final class State extends EntityRenderState {
        float yaw;
    }

    private final Model model = new Model();
    private final Identifier texture = DefaultPlayerSkin.getDefaultTexture();

    public GhostRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
    }

    @Override public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(GhostEntity ghost, State state, float partialTick) {
        super.extractRenderState(ghost, state, partialTick);
        state.yaw = ghost.getYRot(partialTick);
    }

    @Override
    public void submit(State state, PoseStack ps, SubmitNodeCollector collector, CameraRenderState camera) {
        ps.pushPose();
        ps.mulPose(Axis.YP.rotationDegrees(HALF_TURN - state.yaw));
        ps.scale(-1, -1, 1);
        ps.translate(0, -MODEL_DROP, 0);
        //? if >=26.3 {
        /*collector.submitModel(model, state, ps, RenderTypes.entityTranslucentEmissive(texture),
            LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, TINT, null, state.outlineColor);
        *///?} else {
        collector.submitModel(model, state, ps, RenderTypes.entityTranslucentEmissive(texture),
            LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, TINT, null, state.outlineColor, null);
        //?}
        ps.popPose();
        super.submit(state, ps, collector, camera);
    }

    /** Head, body, arms and legs on the player skin's UVs, standing. */
    static final class Model extends EntityModel<State> {
        Model() {
            super(mesh(), RenderTypes::entityTranslucent);
        }

        private static ModelPart mesh() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            root.addOrReplaceChild("head", CubeListBuilder.create().texOffs(0, 0).addBox(-4, -8, -4, 8, 8, 8), PartPose.ZERO);
            root.addOrReplaceChild("body", CubeListBuilder.create().texOffs(16, 16).addBox(-4, 0, -2, 8, 12, 4), PartPose.ZERO);
            root.addOrReplaceChild("right_arm", CubeListBuilder.create().texOffs(40, 16).addBox(-3, -2, -2, 4, 12, 4),
                PartPose.offsetAndRotation(-5, 2, 0, 0, 0, ARM_SPREAD));
            root.addOrReplaceChild("left_arm", CubeListBuilder.create().texOffs(32, 48).addBox(-1, -2, -2, 4, 12, 4),
                PartPose.offsetAndRotation(5, 2, 0, 0, 0, -ARM_SPREAD));
            root.addOrReplaceChild("right_leg", CubeListBuilder.create().texOffs(0, 16).addBox(-2, 0, -2, 4, 12, 4),
                PartPose.offset(-1.9f, 12, 0));
            root.addOrReplaceChild("left_leg", CubeListBuilder.create().texOffs(16, 48).addBox(-2, 0, -2, 4, 12, 4),
                PartPose.offset(1.9f, 12, 0));
            return LayerDefinition.create(mesh, SKIN_SIZE, SKIN_SIZE).bakeRoot();
        }
    }
}
