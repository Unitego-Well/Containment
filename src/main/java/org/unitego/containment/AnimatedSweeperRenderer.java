package org.unitego.containment;

import com.geckolib.animatable.GeoReplacedEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.model.GeoModel;
import com.geckolib.renderer.GeoReplacedEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.util.GeckoLibUtil;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

final class AnimatedSweeperRenderer extends GeoReplacedEntityRenderer<AnimatedSweeperRenderer.Visual, Sweeper, LivingEntityRenderState> {
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/sweeper_a");
	private static final Identifier TEXTURE = Identifier.parse("lobecorp:geckolib/textures/entity/sweeper_a.png");

	static void register(EntityRenderersEvent.RegisterRenderers event) {
		event.registerEntityRenderer(Sweeper.TYPE.get(), AnimatedSweeperRenderer::new);
	}

	private AnimatedSweeperRenderer(EntityRendererProvider.Context context) {
		super(context, new GeoModel<Visual>() {
			@Override public Identifier getModelResource(GeoRenderState state) { return MODEL; }
			@Override public Identifier getTextureResource(GeoRenderState state) { return TEXTURE; }
			@Override public Identifier getAnimationResource(Visual entity) { return MODEL; }
		}, new Visual());
	}

	static final class Visual implements GeoReplacedEntity {
		private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
		private static final RawAnimation MOVE = RawAnimation.begin().thenLoop("move");
		private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

		@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
		@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
			controllers.add(new AnimationController<Visual>("main", 3, state -> state.setAndContinue(state.isMoving() ? MOVE : IDLE)));
		}
	}
}
