package org.unitego.containment;

import com.geckolib.animatable.GeoReplacedEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.renderer.GeoReplacedEntityRenderer;
import com.geckolib.util.GeckoLibUtil;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.unitego.seedoflight.api.client.GeoAssets;

final class AnimatedSweeperRenderer extends GeoReplacedEntityRenderer<AnimatedSweeperRenderer.Visual, Sweeper, LivingEntityRenderState> {
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/sweeper_a");

	static void register(EntityRenderersEvent.RegisterRenderers event) {
		event.registerEntityRenderer(Sweeper.TYPE.get(), AnimatedSweeperRenderer::new);
	}

	private AnimatedSweeperRenderer(EntityRendererProvider.Context context) {
		super(context, new GeoAssets<Visual>(MODEL), new Visual());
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
