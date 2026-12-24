package org.unitego.containment;

import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FruitSkillTest {
	private static final Identifier ATTACK = Identifier.parse("lobecorp:fruit_attack");
	private static final Identifier BARRAGE = Identifier.parse("lobecorp:fruit_bullets");
	private static final Identifier BURST = Identifier.parse("lobecorp:fruit_self_destruct");
	private static final Identifier SLOW = Identifier.parse("lobecorp:melee_movement");
	private final Violet fruit = mock(Violet.class);
	private final Mob target = mock(Mob.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final PathNavigation navigation = mock(PathNavigation.class);
	private final RandomSource random = mock(RandomSource.class);
	private final AttributeInstance speed = mock(AttributeInstance.class);
	private final CombatRelations relations = mock(CombatRelations.class);
	private final AtomicReference<Map<Identifier, Long>> cooldowns = new AtomicReference<>(Map.of());
	private MockedStatic<CombatRelations> resolver;

	@BeforeEach void setup() {
		var server = mock(MinecraftServer.class);
		resolver = mockStatic(CombatRelations.class);
		resolver.when(() -> CombatRelations.get(server)).thenReturn(relations);
		when(level.getServer()).thenReturn(server);
		when(level.getGameTime()).thenReturn(10L);
		var synced = mock(SynchedEntityData.class);
		when(fruit.getEntityData()).thenReturn(synced);
		when(fruit.getUUID()).thenReturn(UUID.randomUUID());
		when(fruit.level()).thenReturn(level);
		doReturn(Violet.FRUIT.get()).when(fruit).getType();
		when(fruit.isAlive()).thenReturn(true);
		when(fruit.getMaxHealth()).thenReturn(190F);
		when(fruit.getNavigation()).thenReturn(navigation);
		var look = mock(LookControl.class);
		when(fruit.getLookControl()).thenReturn(look);
		when(fruit.getHeadRotSpeed()).thenReturn(10);
		when(fruit.getMaxHeadYRot()).thenReturn(75);
		when(fruit.position()).thenReturn(Vec3.ZERO);
		when(fruit.getLookAngle()).thenReturn(new Vec3(1, 0, 0));
		when(fruit.getDeltaMovement()).thenReturn(Vec3.ZERO);
		when(fruit.getBoundingBox()).thenReturn(new AABB(-1, 0, -1, 1, 2, 1));
		when(fruit.getAttribute(Attributes.MOVEMENT_SPEED)).thenReturn(speed);
		when(fruit.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenReturn(3D);
		when(fruit.getRandom()).thenReturn(random);
		when(fruit.canAttack(target)).thenReturn(true);
		when(fruit.hasLineOfSight(target)).thenReturn(true);
		when(fruit.distanceToSqr(target)).thenReturn(3.5 * 3.5);
		when(target.getUUID()).thenReturn(UUID.randomUUID());
		when(target.getBoundingBox()).thenReturn(new AABB(3, 0, -0.5, 4, 2, 0.5));
		when(level.getEntity(target.getUUID())).thenReturn(target);
		when(target.level()).thenReturn(level);
		when(target.isAlive()).thenReturn(true);
		when(target.isAttackable()).thenReturn(true);
		when(target.attackable()).thenReturn(true);
		when(fruit.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenAnswer(call -> cooldowns.get());
		doAnswer(call -> cooldowns.getAndSet(call.getArgument(1))).when(fruit)
				.setData(eq(CombatAttachments.SKILL_COOLDOWNS), anyMap());
		when(fruit.commandSkills()).thenCallRealMethod();
		when(fruit.commandSkill(any(), any())).thenCallRealMethod();
		when(fruit.valid(any())).thenCallRealMethod();
		when(fruit.canReach(any(), anyDouble())).thenCallRealMethod();
		when(fruit.isNaturalCombatAlly(any())).thenCallRealMethod();
		doCallRealMethod().when(fruit).customServerAiStep(level);
		doCallRealMethod().when(fruit).interruptForStun();
		doCallRealMethod().when(fruit).recordDamage(any(), anyFloat());
	}

	@AfterEach void close() { resolver.close(); }

	private void advance(int ticks) {
		for (int tick = 0; tick < ticks; tick++) fruit.customServerAiStep(level);
	}

	private void resetCharge() {
		assertTrue(fruit.commandSkill(BURST, fruit));
		fruit.interruptForStun();
		clearInvocations(navigation);
	}

	@Test void assignedCommandAimsBeforeStartingAndRechecksTheTargetAndCurrentOrder() {
		resetCharge();
		var data = mock(ConductorData.class);
		var unit = mock(ConductorData.Unit.class);
		var server = level.getServer();
		when(data.unit(fruit.getUUID())).thenReturn(unit);
		when(unit.order()).thenReturn(ConductorData.OrderType.NONE);
		try (var orders = mockStatic(ConductorOrders.class); var directory = mockStatic(ConductorData.class)) {
			orders.when(() -> ConductorOrders.assigned(fruit)).thenReturn(true);
			directory.when(() -> ConductorData.get(server)).thenReturn(data);
			assertTrue(fruit.commandSkill(ATTACK, target));
			verify(fruit).setYRot(-10F);
			assertFalse(fruit.commandSkill(BARRAGE, target));
			assertTrue(cooldowns.get().isEmpty());
			when(fruit.hasLineOfSight(target)).thenReturn(false);
			advance(1);
			assertTrue(cooldowns.get().isEmpty());
			when(fruit.hasLineOfSight(target)).thenReturn(true);
			assertTrue(fruit.commandSkill(ATTACK, target));
			when(unit.order()).thenReturn(ConductorData.OrderType.MOVE);
			advance(1);
			assertTrue(cooldowns.get().isEmpty());
			when(unit.order()).thenReturn(ConductorData.OrderType.NONE);
			assertTrue(fruit.commandSkill(ATTACK, target));
			fruit.yRotO = fruit.yBodyRotO = fruit.yHeadRotO = -80F;
			advance(1);
			assertEquals(Map.of(ATTACK, 35L), cooldowns.get());
			advance(14);
			verify(fruit, never()).damage(any(), any(), anyFloat());
			advance(1);
			verify(fruit).damage(level, target, 3F);
		}
	}

	@Test void automaticBarrageWaitsForAlignmentAndDropsAnInvalidTarget() {
		resetCharge();
		when(fruit.getTarget()).thenReturn(target);
		when(fruit.distanceTo(target)).thenReturn(8F);
		when(fruit.distanceToSqr(target)).thenReturn(64D);
		advance(1);
		assertTrue(cooldowns.get().isEmpty());
		fruit.yRotO = fruit.yBodyRotO = fruit.yHeadRotO = -80F;
		advance(1);
		assertEquals(Map.of(BARRAGE, 100L), cooldowns.get());
		when(target.isAlive()).thenReturn(false);
		advance(1);
		verify(fruit).setTarget(null);
	}

	@Test void meleeFollowsAtHalfSpeedAndBlocksBarrageThroughRecoveryEvenWhenCooldownExpires() {
		resetCharge();
		when(fruit.getTarget()).thenReturn(target);
		assertTrue(fruit.commandSkill(ATTACK, target));
		verify(speed).addTransientModifier(new AttributeModifier(SLOW, -0.5,
				AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		assertEquals(Map.of(ATTACK, 35L), cooldowns.get());
		cooldowns.set(Map.of());
		advance(1);
		verify(navigation).moveTo(target, 0.4);
		verify(navigation, never()).stop();
		assertFalse(fruit.commandSkill(BARRAGE, target));
		advance(14);
		verify(fruit).damage(level, target, 3F);
		assertFalse(fruit.commandSkill(BARRAGE, target));
		advance(19);
		assertEquals(List.of(new Offer(ATTACK, true, 1), new Offer(BARRAGE, true, 1)), CommandSkills.available(fruit));
		assertFalse(fruit.commandSkill(BARRAGE, target));
		verify(speed, never()).removeModifier(SLOW);
		advance(1);
		verify(speed).removeModifier(SLOW);
		assertTrue(fruit.commandSkill(BARRAGE, target));
	}

	@Test void barrageStopsNewPathsAndHorizontalMotionUntilAfterItsSingleVolley() {
		resetCharge();
		when(fruit.getDeltaMovement()).thenReturn(new Vec3(1, -0.25, 2));
		when(fruit.distanceToSqr(target)).thenReturn(100D);
		var space = mock(VirtualSpace.class);
		var node = mock(VirtualSpace.Node.class);
		when(space.spawn(any(), eq(160), any(), any())).thenReturn(node);
		try (var shots = mockStatic(VirtualSpace.class)) {
			shots.when(() -> VirtualSpace.of(level)).thenReturn(space);
			assertTrue(fruit.commandSkill(BARRAGE, target));
			advance(39);
			verifyNoInteractions(space);
			advance(1);
			when(fruit.distanceToSqr(target)).thenReturn(9D);
			assertFalse(fruit.commandSkill(ATTACK, target));
			assertEquals(new Offer(ATTACK, true, 1), CommandSkills.available(fruit).getFirst());
			advance(1);
			verify(fruit).getLookAngle();
			verify(space, times(5)).spawn(any(), eq(160), any(), any());
			verify(node, times(5)).track(Identifier.parse("lobecorp:fruit_bullet"), 96);
			verify(navigation, times(42)).stop();
			verify(fruit, times(42)).setDeltaMovement(0, -0.25, 0);
			assertEquals(Map.of(BARRAGE, 100L), cooldowns.get());
			assertTrue(fruit.commandSkill(ATTACK, target));
		}
	}

	@Test void forcedInterruptReleasesOnlyTheActionAndKeepsTheExistingCooldown() {
		resetCharge();
		assertTrue(fruit.commandSkill(ATTACK, target));
		advance(14);
		cooldowns.set(Map.of(ATTACK, 21L));
		Stun.EFFECT.get().onEffectStarted(fruit, 2);
		verify(speed).removeModifier(SLOW);
		assertEquals(List.of(new Offer(ATTACK, true, 21), new Offer(BARRAGE, true, 0)), CommandSkills.available(fruit));
		assertTrue(fruit.commandSkill(BARRAGE, target));
		when(fruit.getEffect(Stun.EFFECT)).thenReturn(new MobEffectInstance(Stun.EFFECT, 20, 2));
		advance(1);
		assertFalse(fruit.commandSkill(ATTACK, target));
		assertTrue(CommandSkills.available(fruit).isEmpty());
		when(fruit.getEffect(Stun.EFFECT)).thenReturn(null);
		assertEquals(Map.of(ATTACK, 21L, BARRAGE, 100L), cooldowns.get());
		advance(40);
		verify(fruit, never()).damage(any(), any(), anyFloat());
	}

	@Test void staleInstanceCannotRedirectMeleeEvenWithTheSameUuid() {
		resetCharge();
		assertTrue(fruit.commandSkill(ATTACK, target));
		var replacement = mock(Mob.class);
		var identity = target.getUUID();
		when(replacement.getUUID()).thenReturn(identity);
		when(replacement.level()).thenReturn(level);
		when(replacement.isAlive()).thenReturn(true);
		when(replacement.isAttackable()).thenReturn(true);
		when(replacement.attackable()).thenReturn(true);
		when(fruit.canAttack(replacement)).thenReturn(true);
		when(fruit.hasLineOfSight(replacement)).thenReturn(true);
		when(level.getEntity(identity)).thenReturn(replacement);
		assertTrue(fruit.valid(replacement));
		advance(15);
		verify(fruit, never()).damage(any(), any(), anyFloat());
		assertFalse(fruit.valid(target));
	}

	@Test void liveTargetChecksApplyAtStartAndAgainAtRelease() {
		resetCharge();
		when(target.attackable()).thenReturn(false);
		assertFalse(fruit.commandSkill(ATTACK, target));
		when(target.attackable()).thenReturn(true);
		when(target.isAttackable()).thenReturn(false);
		assertFalse(fruit.commandSkill(BARRAGE, target));
		when(target.isAttackable()).thenReturn(true);
		var otherLevel = mock(ServerLevel.class);
		when(target.level()).thenReturn(otherLevel);
		assertFalse(fruit.commandSkill(BARRAGE, target));
		when(target.level()).thenReturn(level);
		when(target.isRemoved()).thenReturn(true);
		assertFalse(fruit.commandSkill(ATTACK, target));
		when(target.isRemoved()).thenReturn(false);
		assertEquals(Map.of(), cooldowns.get());
		assertTrue(fruit.commandSkill(BARRAGE, target));
		when(relations.allied(fruit.getUUID(), target.getUUID())).thenReturn(true);
		try (var shots = mockStatic(VirtualSpace.class)) {
			advance(41);
			shots.verifyNoInteractions();
		}
		assertFalse(fruit.commandSkill(ATTACK, target));
	}

	@Test void burstCountsOnlyLostHealthFromLivingAttackersAndResetsAtExactlyTwentyPercent() {
		var source = mock(DamageSource.class);
		assertFalse(fruit.commandSkill(BURST, target));
		assertTrue(fruit.commandSkill(BURST, fruit));
		when(fruit.getHealth()).thenReturn(130F);
		fruit.recordDamage(source, 190F);
		when(source.getEntity()).thenReturn(target);
		fruit.recordDamage(source, 150F);
		fruit.recordDamage(source, 120F);
		fruit.recordDamage(source, 147F);
		assertEquals(List.of(new Offer(BURST, false, 102)), CommandSkills.available(fruit));
		fruit.recordDamage(source, 131F);
		assertFalse(fruit.commandSkill(BURST, fruit));
		assertTrue(fruit.commandSkill(ATTACK, target));
	}

	@Test void stunDuringChargeRequiresThreeNewSuccessfulAdvancesBeforeBurst() {
		assertTrue(fruit.commandSkill(BURST, fruit));
		advance(99);
		Stun.EFFECT.get().onEffectStarted(fruit, 2);
		assertFalse(fruit.commandSkill(BURST, fruit));
		when(fruit.damage(level, target, 3F)).thenReturn(false, true);
		when(random.nextFloat()).thenReturn(0.3F, 0.29F);
		for (int attack = 0; attack < 5; attack++) {
			assertTrue(fruit.commandSkill(ATTACK, target));
			advance(35);
			cooldowns.set(Map.of());
		}
		verify(fruit, times(5)).damage(level, target, 3F);
		verify(random, times(4)).nextFloat();
		assertEquals(List.of(new Offer(BURST, false, 0)), CommandSkills.available(fruit));
		assertTrue(fruit.commandSkill(BURST, fruit));
	}

	@Test void burstHitsOnceWithoutSightAndIgnoresDamageDuringItsTwoActiveTicks() {
		var source = mock(DamageSource.class);
		when(source.getEntity()).thenReturn(target);
		when(target.getBoundingBox()).thenReturn(new AABB(8, 0, 0, 9, 2, 1));
		when(fruit.hasLineOfSight(target)).thenReturn(false);
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(), any())).thenAnswer(call -> {
			Predicate<LivingEntity> filter = call.getArgument(2);
			return List.of(fruit, target).stream().filter(filter).toList();
		});
		assertTrue(fruit.commandSkill(BURST, fruit));
		advance(99);
		verify(fruit, never()).damage(any(), any(), anyFloat());
		advance(1);
		verify(fruit).damage(level, target, 30F);
		fruit.recordDamage(source, 190F);
		advance(1);
		assertEquals(List.of(new Offer(BURST, false, 1)), CommandSkills.available(fruit));
		verify(fruit, never()).discard();
		advance(1);
		verify(fruit).discard();
		verify(fruit).damage(level, target, 30F);
	}
}
