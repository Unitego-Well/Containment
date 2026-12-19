package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.control.EntityGrabUtil;
import org.unitego.seedoflight.api.control.EntityLeapUtil.Trajectory;
import org.unitego.seedoflight.api.control.Stun;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SweeperLeapHitboxTest {
	private final Sweeper owner = mock(Sweeper.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final CombatRelations relations = mock(CombatRelations.class);
	private final DamageSource damage = mock(DamageSource.class);
	private final SweeperLeap leap = new SweeperLeap(owner);
	private final List<LivingEntity> candidates = new ArrayList<>();
	private MockedStatic<CombatRelations> resolver;
	private MockedStatic<EntityGrabUtil> grab;
	private Vec3 feet = Vec3.ZERO;
	private long now;

	@BeforeEach void setup() {
		var server = mock(MinecraftServer.class);
		resolver = mockStatic(CombatRelations.class);
		resolver.when(() -> CombatRelations.get(server)).thenReturn(relations);
		grab = mockStatic(EntityGrabUtil.class);
		when(level.getServer()).thenReturn(server);
		when(level.getGameTime()).thenAnswer(call -> now);
		when(level.clip(any(ClipContext.class)))
				.thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO));
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(), any())).thenAnswer(call -> {
			AABB bounds = call.getArgument(1);
			Predicate<LivingEntity> filter = call.getArgument(2);
			return candidates.stream().filter(mob -> bounds.intersects(mob.getBoundingBox())).filter(filter).toList();
		});
		when(owner.level()).thenReturn(level);
		when(owner.isAlive()).thenReturn(true);
		when(owner.getUUID()).thenReturn(UUID.randomUUID());
		when(owner.getNavigation()).thenReturn(mock(PathNavigation.class));
		when(owner.getLookControl()).thenReturn(mock(LookControl.class));
		when(owner.position()).thenAnswer(call -> feet);
		when(owner.getX()).thenAnswer(call -> feet.x);
		when(owner.getBoundingBox()).thenAnswer(call -> AABB.ofSize(feet.add(0, 0.975, 0), 0.75, 1.95, 0.75));
		when(owner.getDeltaMovement()).thenReturn(new Vec3(1.8, 0, 0));
		when(owner.getMainHandItem()).thenReturn(ItemStack.EMPTY);
		when(owner.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenReturn(6D);
		var sources = mock(DamageSources.class);
		when(owner.damageSources()).thenReturn(sources);
		when(sources.mobAttack(owner)).thenReturn(damage);
		var aim = victim(10);
		when(owner.getTarget()).thenReturn(aim);
		when(owner.distanceToSqr(aim)).thenReturn(100D);
	}

	@AfterEach void close() {
		grab.close();
		resolver.close();
	}

	private LivingEntity victim(double x) {
		var victim = mock(LivingEntity.class);
		when(victim.getUUID()).thenReturn(UUID.randomUUID());
		when(victim.level()).thenReturn(level);
		when(victim.isAlive()).thenReturn(true);
		when(victim.getX()).thenReturn(x);
		when(victim.position()).thenReturn(new Vec3(x, 0, 0));
		when(victim.getBoundingBox()).thenReturn(new AABB(x - 0.05, 0, -0.05, x + 0.05, 0.2, 0.05));
		when(victim.getBbHeight()).thenReturn(0.2F);
		when(victim.getBbWidth()).thenReturn(0.1F);
		when(owner.canAttack(victim)).thenReturn(true);
		return victim;
	}

	private void launch() {
		when(owner.onGround()).thenReturn(true);
		try (var path = mockStatic(LeapPath.class)) {
			path.when(() -> LeapPath.solve(eq(owner), any(Vec3.class)))
					.thenReturn(new Trajectory(new Vec3(1.8, 0.2, 0), 6));
			assertTrue(leap.canUse());
			leap.start();
			for (int tick = 0; tick < 5; tick++) {
				now++;
				leap.tick();
			}
		}
		assertTrue(leap.flying());
		when(owner.onGround()).thenReturn(false);
	}

	private void move(double x, boolean grounded) {
		feet = new Vec3(x, 0, 0);
		when(owner.onGround()).thenReturn(grounded);
		now++;
		leap.tick();
	}

	@Test void firstAndLastSegmentsCatchNarrowTargetsAndLandingUsesItsOwnSphere() {
		var first = victim(0.9);
		var last = victim(2.7);
		var edge = victim(6.15);
		var corner = victim(5.6);
		when(edge.getBoundingBox()).thenReturn(new AABB(6.1, 0, -0.05, 6.2, 0.2, 0.05));
		when(corner.getBoundingBox()).thenReturn(new AABB(5.55, 0, 1.95, 5.65, 0.2, 2.05));
		candidates.addAll(List.of(first, last, edge, corner));
		var order = new ArrayList<String>();
		when(first.hurtServer(level, damage, 0.9F)).thenReturn(true);
		grab.when(() -> EntityGrabUtil.grab(owner, last, 3)).thenAnswer(call -> order.add("grab"));
		grab.when(() -> EntityGrabUtil.releaseAll(owner)).thenAnswer(call -> {
			order.add("release");
			return null;
		});
		when(owner.doHurtTarget(level, last)).thenAnswer(call -> order.add("land"));
		launch();
		verify(first, never()).hurtServer(any(), any(), anyFloat());
		move(1.8, false);
		verify(first).hurtServer(level, damage, 0.9F);
		grab.verify(() -> EntityGrabUtil.grab(owner, first, 3));
		verify(last, never()).hurtServer(any(), any(), anyFloat());
		move(3.6, true);
		assertFalse(leap.flying());
		assertEquals(List.of("grab", "release", "land"), order);
		verify(last).hurtServer(level, damage, 0.9F);
		grab.verify(() -> EntityGrabUtil.grab(owner, last, 3));
		grab.verify(() -> EntityGrabUtil.releaseAll(owner));
		verify(owner).doHurtTarget(level, last);
		verify(last).knockback(1, 3.6 - 2.7, 0);
		verify(last).addEffect(argThat(effect -> effect.is(Stun.EFFECT) && effect.getDuration() == 60), eq(owner));
		verify(owner).doHurtTarget(level, edge);
		verify(edge, never()).addEffect(any(MobEffectInstance.class), any());
		verify(edge, never()).knockback(anyDouble(), anyDouble(), anyDouble());
		verify(owner, never()).doHurtTarget(level, corner);
		verify(owner, never()).doHurtTarget(level, first);
		leap.stop();
		grab.verify(() -> EntityGrabUtil.releaseAll(owner));
	}

	@Test void failedContactIsConsumedUntilCancellationAndTheNextLaunchHasFreshHistory() {
		var victim = victim(0);
		var gap = victim(4);
		var ally = victim(0.3);
		when(relations.allied(owner.getUUID(), ally.getUUID())).thenReturn(true);
		candidates.addAll(List.of(victim, gap, ally));
		launch();
		move(0.2, false);
		verify(victim).hurtServer(level, damage, 0.9F);
		grab.verify(() -> EntityGrabUtil.grab(owner, victim, 3));
		verify(ally, never()).hurtServer(any(), any(), anyFloat());
		leap.stop();
		leap.stop();
		grab.verify(() -> EntityGrabUtil.releaseAll(owner));
		verify(owner).setDiscardFriction(false);
		verify(owner, never()).doHurtTarget(any(), any());
		now += 100;
		feet = new Vec3(7, 0, 0);
		when(victim.getBoundingBox()).thenReturn(AABB.ofSize(feet, 0.1, 0.2, 0.1));
		launch();
		verify(victim, times(2)).hurtServer(level, damage, 0.9F);
		verify(gap, never()).hurtServer(any(), any(), anyFloat());
		leap.stop();
	}

	@Test void leavingTheLaunchWorldClosesFlightBeforeTheLastSegmentOrLanding() {
		launch();
		move(1.8, false);
		var other = mock(ServerLevel.class);
		when(owner.level()).thenReturn(other);
		move(3.6, true);
		assertFalse(leap.flying());
		assertFalse(leap.canContinueToUse());
		grab.verify(() -> EntityGrabUtil.releaseAll(owner));
		verify(owner).setDiscardFriction(false);
		verify(owner, never()).doHurtTarget(any(), any());
		verify(other, never()).getEntitiesOfClass(eq(LivingEntity.class), any(), any());
	}

	@Test void damageCallbackCanCancelBeforeGrabOrAnotherContact() {
		var first = victim(1.8);
		var second = victim(1.5);
		candidates.addAll(List.of(second, first));
		when(first.hurtServer(level, damage, 0.9F)).thenAnswer(call -> {
			leap.stop();
			return true;
		});
		launch();
		move(1.8, false);
		assertFalse(leap.flying());
		verify(second, never()).hurtServer(any(), any(), anyFloat());
		grab.verify(() -> EntityGrabUtil.releaseAll(owner));
		grab.verifyNoMoreInteractions();
	}
}
