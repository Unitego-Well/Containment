package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.control.Stun;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SweeperAttackTest {
	private static final Identifier ATTACK = Identifier.parse("lobecorp:sweeper_attack");
	private final Sweeper owner = mock(Sweeper.class);
	private final SweeperAttack attack = new SweeperAttack(owner);
	private final ServerLevel level = mock(ServerLevel.class);
	private final CombatRelations relations = mock(CombatRelations.class);
	private final AttributeInstance damage = new AttributeInstance(Attributes.ATTACK_DAMAGE, _ -> {});
	private final AtomicReference<Map<Identifier, Long>> cooldowns = new AtomicReference<>(Map.of());
	private final List<LivingEntity> candidates = new ArrayList<>();
	private MockedStatic<CombatRelations> resolver;
	private LivingEntity primary;
	private int animation;
	private long now;

	@BeforeEach void setup() {
		var server = mock(MinecraftServer.class);
		resolver = mockStatic(CombatRelations.class);
		resolver.when(() -> CombatRelations.get(server)).thenReturn(relations);
		when(level.getServer()).thenReturn(server);
		when(level.getGameTime()).thenAnswer(call -> now);
		when(level.clip(any(ClipContext.class))).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO));
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(), any())).thenAnswer(call -> {
			AABB bounds = call.getArgument(1);
			Predicate<LivingEntity> filter = call.getArgument(2);
			return candidates.stream().filter(mob -> bounds.intersects(mob.getBoundingBox())).filter(filter).toList();
		});
		when(owner.level()).thenReturn(level);
		when(owner.isAlive()).thenReturn(true);
		when(owner.getUUID()).thenReturn(UUID.randomUUID());
		when(owner.position()).thenReturn(Vec3.ZERO);
		when(owner.getBoundingBox()).thenReturn(new AABB(-0.375, 0, -0.375, 0.375, 1.95, 0.375));
		when(owner.getNavigation()).thenReturn(mock(PathNavigation.class));
		when(owner.getLookControl()).thenReturn(mock(LookControl.class));
		when(owner.getRandom()).thenReturn(RandomSource.create(17));
		when(owner.getHeadRotSpeed()).thenReturn(10);
		when(owner.getMaxHeadYRot()).thenReturn(75);
		when(owner.getMainHandItem()).thenReturn(ItemStack.EMPTY);
		when(owner.getWeaponItem()).thenReturn(ItemStack.EMPTY);
		damage.setBaseValue(6);
		when(owner.getAttribute(Attributes.ATTACK_DAMAGE)).thenReturn(damage);
		when(owner.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenAnswer(call -> damage.getValue());
		when(owner.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenAnswer(call -> cooldowns.get());
		doAnswer(call -> cooldowns.getAndSet(call.getArgument(1))).when(owner)
				.setData(eq(CombatAttachments.SKILL_COOLDOWNS), anyMap());
		doAnswer(call -> {
			animation = call.getArgument(0);
			return null;
		}).when(owner).setAttackStage(anyInt());
		primary = victim(0, 0, 2);
		when(owner.getTarget()).thenReturn(primary);
	}

	@AfterEach void close() { resolver.close(); }

	private LivingEntity victim(double x, double y, double z) {
		var victim = mock(LivingEntity.class);
		var feet = new Vec3(x, y, z);
		when(victim.level()).thenReturn(level);
		when(victim.getUUID()).thenReturn(UUID.randomUUID());
		when(victim.isAlive()).thenReturn(true);
		when(victim.isAttackable()).thenReturn(true);
		when(victim.attackable()).thenReturn(true);
		when(victim.position()).thenReturn(feet);
		when(victim.getBoundingBox()).thenReturn(AABB.ofSize(feet.add(0, 0.1, 0), 0.1, 0.2, 0.1));
		when(victim.getDeltaMovement()).thenReturn(Vec3.ZERO);
		when(victim.getItemBySlot(any(EquipmentSlot.class))).thenReturn(ItemStack.EMPTY);
		when(owner.canAttack(victim)).thenReturn(true);
		when(owner.hasLineOfSight(victim)).thenReturn(true);
		when(owner.distanceToSqr(victim)).thenReturn(feet.lengthSqr());
		return victim;
	}

	private void ticks(int count) {
		for (int tick = 0; tick < count; tick++) {
			now++;
			attack.tick();
			finishTick();
		}
	}

	private void finishTick() {
		attack.schedule(level);
		NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
	}

	@Test void pursuitChainsDuringRecoveryAndHealsOnlyTheHealthActuallyLost() {
		var sources = mock(DamageSources.class);
		var source = mock(DamageSource.class);
		when(owner.damageSources()).thenReturn(sources);
		when(sources.mobAttack(owner)).thenReturn(source);
		doCallRealMethod().when(owner).doHurtTarget(level, primary);
		when(primary.hurtServer(eq(level), eq(source), anyFloat())).thenReturn(true);
		when(primary.getHealth()).thenReturn(20F, 17F, 17F, 17F, 17F, 12F);
		candidates.add(primary);
		assertTrue(attack.canUse());
		attack.start();
		ticks(5);
		assertEquals(1, animation);
		verify(owner, never()).swing(InteractionHand.MAIN_HAND);
		verify(owner, never()).doHurtTarget(any(), any());
		ticks(1);
		verify(primary).hurtServer(level, source, 12F);
		verify(owner).heal(3F);
		assertEquals(6, damage.getValue());
		ticks(5);
		assertEquals(2, animation);
		verify(owner, times(1)).doHurtTarget(level, primary);
		ticks(1);
		verify(primary, times(2)).hurtServer(level, source, 12F);
		verify(owner, times(1)).heal(anyFloat());
		ticks(5);
		assertEquals(3, animation);
		verify(owner, times(2)).doHurtTarget(level, primary);
		ticks(1);
		verify(primary).hurtServer(level, source, 15F);
		verify(owner).heal(5F);
		assertEquals(6, damage.getValue());
		ticks(13);
		assertEquals(3, animation);
		assertTrue(cooldowns.get().isEmpty());
		ticks(1);
		assertEquals(0, animation);
		assertEquals(Map.of(ATTACK, 20L), cooldowns.get());
		ticks(6);
		verify(owner, times(3)).swing(InteractionHand.MAIN_HAND);
		verify(owner, times(3)).doHurtTarget(level, primary);
	}

	@Test void pendingContactsRunOnceAndOnlyAtTheEndOfTheirOwnLevelTick() {
		candidates.add(primary);
		ticks(4);
		attack.schedule(level);
		attack.schedule(level);
		NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
		NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
		attack.schedule(level);
		NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, mock(ServerLevel.class)));
		verify(owner, never()).swing(InteractionHand.MAIN_HAND);
		NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
		verify(owner).swing(InteractionHand.MAIN_HAND);
		verify(owner).doHurtTarget(level, primary);
	}

	@Test void sectorFollowsYawAndCountsTwoDistinctSuccessfulContactsAcrossRecovery() {
		var refused = victim(0.2, 0, 0.2);
		var first = victim(0.45, 0, 0.45);
		var late = victim(0.9, 0, 0);
		var extra = victim(1.3, 0, 0);
		var rear = victim(0, 0, -0.7);
		var high = victim(0, 3.1, 0.7);
		var far = victim(0, 0, 2.2);
		var ally = victim(0, 0, 0.3);
		when(relations.allied(owner.getUUID(), ally.getUUID())).thenReturn(true);
		candidates.addAll(List.of(extra, late, first, refused, rear, high, far, ally));
		when(owner.doHurtTarget(eq(level), any())).thenReturn(true);
		when(owner.doHurtTarget(level, refused)).thenReturn(false);
		ticks(6);
		verify(owner).doHurtTarget(level, refused);
		verify(owner).doHurtTarget(level, first);
		verify(owner, times(2)).doHurtTarget(any(), any());
		when(owner.getTarget()).thenReturn(null);
		when(owner.getYRot()).thenReturn(-90F);
		ticks(13);
		verify(owner, times(2)).doHurtTarget(level, refused);
		verify(owner).doHurtTarget(level, late);
		verify(owner, times(4)).doHurtTarget(any(), any());
		assertEquals(6, damage.getValue());
	}

	@Test void emptySwingKeepsTenTickContinuationEvenWhenPursuitStops() {
		ticks(6);
		when(owner.getTarget()).thenReturn(null);
		ticks(13);
		assertEquals(1, animation);
		ticks(1);
		assertEquals(0, animation);
		attack.stop();
		now += 9;
		finishTick();
		assertTrue(cooldowns.get().isEmpty());
		when(owner.getTarget()).thenReturn(primary);
		ticks(1);
		assertEquals(0, animation);
		assertEquals(Map.of(ATTACK, 20L), cooldowns.get());
		cooldowns.set(Map.of());
		ticks(1);
		assertEquals(1, animation);
	}

	@Test void activationRechecksFeetRangeAndInterruptedWindupDoesNotAdvance() {
		when(owner.hasLineOfSight(primary)).thenReturn(false);
		ticks(1);
		assertEquals(0, animation);
		when(owner.hasLineOfSight(primary)).thenReturn(true);
		ticks(5);
		when(owner.distanceToSqr(primary)).thenReturn(4.0001);
		ticks(1);
		assertEquals(0, animation);
		verify(owner, never()).swing(InteractionHand.MAIN_HAND);
		when(owner.distanceToSqr(primary)).thenReturn(4D);
		ticks(1);
		assertEquals(1, animation);
		when(owner.getEffect(Stun.EFFECT)).thenReturn(new MobEffectInstance(Stun.EFFECT, 20, 2));
		assertFalse(attack.canContinueToUse());
		finishTick();
		assertEquals(0, animation);
		assertFalse(attack.canUse());
		when(owner.getEffect(Stun.EFFECT)).thenReturn(null);
		ticks(1);
		assertEquals(1, animation);
		assertTrue(cooldowns.get().isEmpty());
	}

	@Test void strongStunDuringDamageStopsTheRemainingContactsAndRemovesTheModifier() {
		var closer = victim(0, 0, 1);
		candidates.addAll(List.of(primary, closer));
		var stun = new MobEffectInstance(Stun.EFFECT, 20, 2);
		when(owner.doHurtTarget(level, closer)).thenAnswer(call -> {
			assertEquals(12, damage.getValue());
			when(owner.getEffect(Stun.EFFECT)).thenReturn(stun);
			return true;
		});
		ticks(6);
		verify(owner).doHurtTarget(level, closer);
		verify(owner, never()).doHurtTarget(level, primary);
		assertEquals(6, damage.getValue());
		assertEquals(0, animation);
		assertTrue(cooldowns.get().isEmpty());
	}

	@Test void challengeOnlyHitsItsAssignedTargetAndCanResumeBeforeExpiry() {
		var bystander = victim(0, 0, 1);
		candidates.addAll(List.of(primary, bystander));
		when(owner.challenge()).thenReturn(UUID.randomUUID());
		doReturn(primary.getUUID()).when(owner).challengeTarget();
		when(owner.doHurtTarget(level, primary)).thenReturn(true);
		ticks(6);
		verify(owner).engage(primary);
		verify(owner).doHurtTarget(level, primary);
		verify(owner, never()).doHurtTarget(level, bystander);
		when(owner.getTarget()).thenReturn(bystander);
		assertFalse(Sweeper.hostile(owner, bystander));
		when(owner.getTarget()).thenReturn(null);
		ticks(22);
		when(owner.getTarget()).thenReturn(primary);
		ticks(1);
		assertEquals(2, animation);
		ticks(5);
		verify(owner, times(2)).doHurtTarget(level, primary);
		verify(owner, never()).doHurtTarget(level, bystander);
		assertTrue(cooldowns.get().isEmpty());
	}

	@Test void leapCanOnlyReplaceRecoveryAndCleanupCannotRunInParallel() {
		var melee = new WrappedGoal(1, attack);
		var leap = new WrappedGoal(0, new SweeperLeap(owner));
		var cleanup = new WrappedGoal(2, new SweeperCleanup(owner));
		assertTrue(melee.getFlags().containsAll(cleanup.getFlags()));
		assertTrue(leap.getFlags().containsAll(melee.getFlags()));
		melee.start();
		ticks(5);
		assertFalse(melee.canBeReplacedBy(leap));
		ticks(1);
		assertTrue(melee.canBeReplacedBy(leap));
		assertFalse(melee.canBeReplacedBy(cleanup));
		melee.stop();
		assertEquals(0, animation);
		assertEquals(Map.of(ATTACK, 20L), cooldowns.get());
	}
}
