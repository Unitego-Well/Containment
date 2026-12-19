package org.unitego.containment;

import com.geckolib.animatable.GeoReplacedEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.animation.object.LoopType;
import com.geckolib.animation.object.PlayState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.GeoReplacedEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.layer.builtin.AutoGlowingGeoLayer;
import com.geckolib.util.GeckoLibUtil;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.PathfinderMob;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.unitego.seedoflight.api.client.GeoAssets;

final class AnimatedSweeperRenderer extends GeoReplacedEntityRenderer<AnimatedSweeperRenderer.Visual, PathfinderMob, LivingEntityRenderState> {
	private static final Identifier MODEL = Identifier.parse("lobecorp:entity/sweeper_a");
	private static final Identifier FRUIT_MODEL = Identifier.parse("lobecorp:entity/fruit_of_understanding");
	private static final Identifier SHRINE_MODEL = Identifier.parse("lobecorp:entity/grant_us_love");
	private static final DataTicket<Integer> ATTACK_STAGE = DataTicket.create("containment:sweeper_attack", Integer.class);
	private static final DataTicket<Integer> SWEEPER_ACTION = DataTicket.create("containment:sweeper_action", Integer.class);
	private static final DataTicket<Integer> VIOLET_ACTION = DataTicket.create("containment:violet_action", Integer.class);

	static void register(EntityRenderersEvent.RegisterRenderers event) {
		event.registerEntityRenderer(Sweeper.TYPE.get(), context -> new AnimatedSweeperRenderer(context, MODEL, "move"));
		event.registerEntityRenderer(Violet.FRUIT.get(), context -> new AnimatedSweeperRenderer(context, FRUIT_MODEL, "walk"));
		event.registerEntityRenderer(Violet.SHRINE.get(), context -> new AnimatedSweeperRenderer(context, SHRINE_MODEL, null));
		FruitBulletRenderer.register();
	}

	private AnimatedSweeperRenderer(EntityRendererProvider.Context context, Identifier model, String movement) {
		super(context, new GeoAssets<Visual>(model), new Visual(movement, MODEL.equals(model), FRUIT_MODEL.equals(model)));
		withRenderLayer(renderer -> new AutoGlowingGeoLayer(renderer));
	}

	@Override public void addRenderData(Visual visual, PathfinderMob entity, LivingEntityRenderState state, float partialTick) {
		if (entity instanceof Sweeper sweeper) {
			((GeoRenderState) state).addGeckolibData(ATTACK_STAGE, sweeper.attackStage());
			((GeoRenderState) state).addGeckolibData(SWEEPER_ACTION, sweeper.action());
		}
		if (entity instanceof Violet violet) {
			((GeoRenderState) state).addGeckolibData(VIOLET_ACTION, violet.action());
		}
	}

	static final class Visual implements GeoReplacedEntity {
		private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
		private static final RawAnimation FIRST = RawAnimation.begin().thenPlay("attack");
		private static final RawAnimation SECOND = RawAnimation.begin().thenPlay("attack2");
		private static final RawAnimation THIRD = RawAnimation.begin().thenPlay("attack3");
		private static final RawAnimation LEAP = RawAnimation.begin().then("leap", LoopType.HOLD_ON_LAST_FRAME);
		private static final RawAnimation LEAP_FLIGHT = RawAnimation.begin().then("leap_flight", LoopType.HOLD_ON_LAST_FRAME);
		private static final RawAnimation LEAP_LAND = RawAnimation.begin().then("leap2", LoopType.HOLD_ON_LAST_FRAME);
		private static final RawAnimation CLEAR_START = RawAnimation.begin().then("clear", LoopType.HOLD_ON_LAST_FRAME);
		private static final RawAnimation CLEAR_LOOP = RawAnimation.begin().thenLoop("clear2");
		private static final RawAnimation CLEAR_END = RawAnimation.begin().then("clear3", LoopType.HOLD_ON_LAST_FRAME);
		private static final RawAnimation FRUIT_ATTACK = RawAnimation.begin().thenPlay("normal_attack");
		private static final RawAnimation FRUIT_BULLET = RawAnimation.begin().thenPlay("bullet_attack");
		private static final RawAnimation FRUIT_CHARGE = RawAnimation.begin().thenLoop("self_destruct_charge");
		private static final RawAnimation FRUIT_EXPLODE = RawAnimation.begin().thenPlay("self_destruct_explode");
		private static final RawAnimation FRUIT_INTERRUPTED = RawAnimation.begin().thenPlay("self_destruct_interrupted");
		private final RawAnimation move;
		private final boolean sweeper;
		private final boolean fruit;
		private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
		Visual(String movement, boolean sweeper, boolean fruit) {
			move = movement == null ? null : RawAnimation.begin().thenLoop(movement);
			this.sweeper = sweeper;
			this.fruit = fruit;
		}

		@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
		@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
			if (move != null) controllers.add(new AnimationController<Visual>("main", 3, state -> state.setAndContinue(state.isMoving() ? move : IDLE)));
			if (sweeper) controllers.add(new AnimationController<Visual>("action", 2, state -> switch (state.getDataOrDefault(SWEEPER_ACTION, 0)) {
				case Sweeper.ACTION_ATTACK_FIRST -> state.setAndContinue(FIRST);
				case Sweeper.ACTION_ATTACK_SECOND -> state.setAndContinue(SECOND);
				case Sweeper.ACTION_ATTACK_THIRD -> state.setAndContinue(THIRD);
				case Sweeper.ACTION_LEAP -> state.setAndContinue(LEAP);
				case Sweeper.ACTION_LEAP_FLIGHT -> state.setAndContinue(LEAP_FLIGHT);
				case Sweeper.ACTION_LEAP_LAND -> state.setAndContinue(LEAP_LAND);
				case Sweeper.ACTION_CLEAR_START -> state.setAndContinue(CLEAR_START);
				case Sweeper.ACTION_CLEAR_LOOP -> state.setAndContinue(CLEAR_LOOP);
				case Sweeper.ACTION_CLEAR_END -> state.setAndContinue(CLEAR_END);
				default -> PlayState.STOP;
			}));
			if (fruit) controllers.add(new AnimationController<Visual>("action", 2, state -> switch (state.getDataOrDefault(VIOLET_ACTION, 0)) {
				case Violet.ACTION_ATTACK -> state.setAndContinue(FRUIT_ATTACK);
				case Violet.ACTION_BULLET -> state.setAndContinue(FRUIT_BULLET);
				case Violet.ACTION_SELF_DESTRUCT_CHARGE -> state.setAndContinue(FRUIT_CHARGE);
				case Violet.ACTION_SELF_DESTRUCT_EXPLODE -> state.setAndContinue(FRUIT_EXPLODE);
				case Violet.ACTION_SELF_DESTRUCT_INTERRUPTED -> state.setAndContinue(FRUIT_INTERRUPTED);
				default -> PlayState.STOP;
			}));
		}
	}
}
