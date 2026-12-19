package org.unitego.containment;

import com.geckolib.animatable.GeoAnimatable;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.constant.DataTickets;
import com.geckolib.renderer.GeoObjectRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.layer.builtin.AutoGlowingGeoLayer;
import com.geckolib.util.GeckoLibUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.client.GeoAssets;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.util.ArrayList;
import java.util.List;

final class FruitBulletRenderer {
	private static final Identifier TYPE = Identifier.parse("lobecorp:fruit_bullet");
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/fruit_bullet");
	private static final ContextKey<List<Frame>> FRAMES = new ContextKey<>(Identifier.parse("containment:fruit_bullet_frames"));
	private static final BulletVisual VISUAL = new BulletVisual();
	private static final GeoObjectRenderer<BulletVisual, Void, GeoRenderState> RENDERER =
			createRenderer();
	private static boolean registered;

	private FruitBulletRenderer() {}

	private static GeoObjectRenderer<BulletVisual, Void, GeoRenderState> createRenderer() {
		var renderer = new GeoObjectRenderer<BulletVisual, Void, GeoRenderState>(new GeoAssets<BulletVisual>(MODEL));
		renderer.withRenderLayer(current -> new AutoGlowingGeoLayer<>(current));
		return renderer;
	}

	static void register() {
		if (registered) return;
		registered = true;
		NeoForge.EVENT_BUS.addListener(FruitBulletRenderer::extract);
		NeoForge.EVENT_BUS.addListener(FruitBulletRenderer::submit);
	}

	private static void extract(ExtractLevelRenderStateEvent event) {
		if (!Containment.STANDALONE) {
			event.getRenderState().setRenderData(FRAMES, List.of());
			return;
		}
		var game = Minecraft.getInstance();
		var player = game.player;
		if (player == null || game.level != event.getLevel()) {
			event.getRenderState().setRenderData(FRAMES, List.of());
			return;
		}
		var level = event.getLevel();
		long now = level.getGameTime();
		float partial = event.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		var frames = new ArrayList<Frame>();
		for (var view : VirtualSpace.views(player)) {
			if (!TYPE.equals(view.type()) || !level.dimension().identifier().equals(view.dimension()) || now >= view.expires()) continue;
			var position = view.sample(now, partial);
			var block = BlockPos.containing(position);
			if (!level.hasChunkAt(block)) continue;
			int light = LevelRenderer.getLightCoords(level, block);
			var state = RENDERER.fillRenderState(VISUAL, null, RENDERER.createRenderState(VISUAL, null), partial);
			state.addGeckolibData(DataTickets.PACKED_LIGHT, light);
			frames.add(new Frame(position, view.velocity(), light, state));
		}
		event.getRenderState().setRenderData(FRAMES, List.copyOf(frames));
	}

	private static void submit(SubmitCustomGeometryEvent event) {
		var frames = event.getLevelRenderState().getRenderData(FRAMES);
		if (frames == null || frames.isEmpty()) return;
		var camera = event.getLevelRenderState().cameraRenderState;
		for (var frame : frames) {
			var poses = event.getPoseStack();
			poses.pushPose();
			try {
				poses.translate(frame.position.x - camera.pos.x, frame.position.y - camera.pos.y, frame.position.z - camera.pos.z);
				orient(poses, frame.velocity);
				frame.state.addGeckolibData(DataTickets.PACKED_LIGHT, frame.light);
				RENDERER.performRenderPass(frame.state, poses, event.getSubmitNodeCollector(), camera);
			} finally {
				poses.popPose();
			}
		}
	}

	private static void orient(PoseStack poses, Vec3 velocity) {
		if (velocity.lengthSqr() < 1.0e-8) return;
		poses.mulPose(Axis.YP.rotation((float) Math.atan2(velocity.x, velocity.z)));
		poses.mulPose(Axis.XP.rotation((float) -Math.atan2(velocity.y, velocity.horizontalDistance())));
	}

	private record Frame(Vec3 position, Vec3 velocity, int light, GeoRenderState state) {}

	private static final class BulletVisual implements GeoAnimatable {
		private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("bullet_idle");
		private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

		@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
			controllers.add(new AnimationController<BulletVisual>("main", 0, state -> state.setAndContinue(IDLE)));
		}

		@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
	}
}
