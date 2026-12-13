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
import net.minecraft.world.entity.PathfinderMob;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.unitego.seedoflight.api.client.GeoAssets;

final class AnimatedSweeperRenderer extends GeoReplacedEntityRenderer<AnimatedSweeperRenderer.Visual, PathfinderMob, LivingEntityRenderState> {
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/sweeper_a");

	static void register(EntityRenderersEvent.RegisterRenderers event) {
		event.registerEntityRenderer(Sweeper.TYPE.get(), context -> new AnimatedSweeperRenderer(context, MODEL, "move"));
		event.registerEntityRenderer(Violet.FRUIT.get(), context -> new AnimatedSweeperRenderer(context,
				Identifier.parse("lobecorp:entity/fruit_of_understanding"), "walk"));
		event.registerEntityRenderer(Violet.SHRINE.get(), context -> new AnimatedSweeperRenderer(context,
				Identifier.parse("lobecorp:entity/grant_us_love"), null));
	}

	private AnimatedSweeperRenderer(EntityRendererProvider.Context context, Identifier model, String movement) {
		super(context, new GeoAssets<Visual>(model), new Visual(movement));
	}

	static final class Visual implements GeoReplacedEntity {
		private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
		private final RawAnimation move;
		private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
		Visual(String movement) { move = movement == null ? null : RawAnimation.begin().thenLoop(movement); }

		@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
		@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
			if (move != null) controllers.add(new AnimationController<Visual>("main", 3, state -> state.setAndContinue(state.isMoving() ? move : IDLE)));
		}
	}
}
