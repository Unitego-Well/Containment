package org.unitego.containment;

import com.geckolib.animatable.GeoReplacedEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.animation.object.PlayState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.GeoReplacedEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.util.GeckoLibUtil;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.PathfinderMob;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.unitego.seedoflight.api.client.GeoAssets;

final class AnimatedSweeperRenderer extends GeoReplacedEntityRenderer<AnimatedSweeperRenderer.Visual, PathfinderMob, LivingEntityRenderState> {
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/sweeper_a");
	private static final DataTicket<Integer> ATTACK_STAGE = DataTicket.create("containment:sweeper_attack", Integer.class);

	static void register(EntityRenderersEvent.RegisterRenderers event) {
		event.registerEntityRenderer(Sweeper.TYPE.get(), context -> new AnimatedSweeperRenderer(context, MODEL, "move"));
		event.registerEntityRenderer(Violet.FRUIT.get(), context -> new AnimatedSweeperRenderer(context,
				Identifier.parse("lobecorp:entity/fruit_of_understanding"), "walk"));
		event.registerEntityRenderer(Violet.SHRINE.get(), context -> new AnimatedSweeperRenderer(context,
				Identifier.parse("lobecorp:entity/grant_us_love"), null));
	}

	private AnimatedSweeperRenderer(EntityRendererProvider.Context context, Identifier model, String movement) {
		super(context, new GeoAssets<Visual>(model), new Visual(movement, MODEL.equals(model)));
	}

	@Override public void addRenderData(Visual visual, PathfinderMob entity, LivingEntityRenderState state, float partialTick) {
		if (entity instanceof Sweeper sweeper) {
			((GeoRenderState) state).addGeckolibData(ATTACK_STAGE, sweeper.attackStage());
		}
	}

	static final class Visual implements GeoReplacedEntity {
		private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
		private static final RawAnimation FIRST = RawAnimation.begin().thenPlay("attack");
		private static final RawAnimation SECOND = RawAnimation.begin().thenPlay("attack2");
		private static final RawAnimation THIRD = RawAnimation.begin().thenPlay("attack3");
		private final RawAnimation move;
		private final boolean sweeper;
		private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
		Visual(String movement, boolean sweeper) {
			move = movement == null ? null : RawAnimation.begin().thenLoop(movement);
			this.sweeper = sweeper;
		}

		@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
		@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
			if (move != null) controllers.add(new AnimationController<Visual>("main", 3, state -> state.setAndContinue(state.isMoving() ? move : IDLE)));
			if (sweeper) controllers.add(new AnimationController<Visual>("action", 2, state -> switch (state.getDataOrDefault(ATTACK_STAGE, 0)) {
				case 1 -> state.setAndContinue(FIRST);
				case 2 -> state.setAndContinue(SECOND);
				case 3 -> state.setAndContinue(THIRD);
				default -> PlayState.STOP;
			}));
		}
	}
}
