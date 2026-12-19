package org.unitego.containment;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.effect.MobEffectInstance;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.control.Stun;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.unitego.seedoflight.api.control.EntityGrabUtil;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.unitego.seedoflight.api.combat.Remains;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SweeperTest {
	private final Sweeper mob = mock(Sweeper.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final DamageSource source = mock(DamageSource.class);
	private final LivingEntity attacker = mock(LivingEntity.class);

	@BeforeEach void setup() {
		when(mob.level()).thenReturn(level);
		when(level.getGameTime()).thenReturn(100L);
		when(mob.getMaxHealth()).thenReturn(25F);
		when(mob.getHealth()).thenReturn(10F);
		when(mob.canAttack(attacker)).thenReturn(true);
		when(source.getEntity()).thenReturn(attacker);
		when(mob.biomass()).thenCallRealMethod();
		doCallRealMethod().when(mob).setBiomass(anyFloat());
		doCallRealMethod().when(mob).recover(anyLong());
	}

	private float damage(float amount) {
		var container = new DamageContainer(source, amount);
		return NeoForge.EVENT_BUS.post(new LivingDamageEvent.Pre(mob, container)).getNewDamage();
	}

	@Test void storedLeapDelaySkipsPathfindingAndCleanupCancellationLocksBothSkills() {
		var leap = Identifier.parse("lobecorp:sweeper_leap");
		var sweep = Identifier.parse("lobecorp:sweeper_sweep");
		var reassemble = Identifier.parse("lobecorp:sweeper_reassemble");
		var values = new AtomicReference<>(Map.of(leap, 42L));
		when(mob.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenAnswer(call -> values.get());
		doAnswer(call -> values.getAndSet(call.getArgument(1))).when(mob).setData(eq(CombatAttachments.SKILL_COOLDOWNS), anyMap());
		when(mob.isAlive()).thenReturn(true);
		when(mob.onGround()).thenReturn(true);
		assertFalse(new SweeperLeap(mob).canUse());
		verify(mob, never()).getTarget();
		var navigation = mock(PathNavigation.class);
		when(mob.getNavigation()).thenReturn(navigation);
		var cleanup = new SweeperCleanup(mob);
		cleanup.start();
		when(mob.getEffect(Stun.EFFECT)).thenReturn(new MobEffectInstance(Stun.EFFECT, 10, 2));
		assertFalse(cleanup.canUse());
		cleanup.stop();
		assertEquals(Map.of(leap, 42L, sweep, 15L, reassemble, 15L), values.get());
		verify(navigation).stop();
	}

	@Test void leapChecksSizeIndependentlyOfDamageAndNeverRepeatsAContact() {
		var leap = new SweeperLeap(mob);
		var sources = mock(DamageSources.class);
		when(mob.damageSources()).thenReturn(sources);
		when(sources.mobAttack(mob)).thenReturn(source);
		when(mob.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenReturn(6D);
		when(attacker.getUUID()).thenReturn(UUID.randomUUID());
		when(attacker.getBbHeight()).thenReturn(2.5F);
		try (var grab = mockStatic(EntityGrabUtil.class)) {
			leap.contact(level, attacker);
			leap.contact(level, attacker);
			verify(attacker).hurtServer(level, source, 0.9F);
			grab.verify(() -> EntityGrabUtil.grab(mob, attacker, 3));
			var large = mock(LivingEntity.class);
			when(large.getUUID()).thenReturn(UUID.randomUUID());
			when(large.getBbWidth()).thenReturn(2.51F);
			leap.contact(level, large);
			verify(large).hurtServer(level, source, 0.9F);
			grab.verifyNoMoreInteractions();
		}
	}

	@Test void cleanupUsesBoxEdgesAndKeepsChallengeMembersOut() {
		var worker = new AABB(0, 0, 0, 1, 2, 1);
		assertTrue(SweeperCleanup.near(worker, new AABB(1.5, 0, 0, 3, 1, 1)));
		assertFalse(SweeperCleanup.near(worker, new AABB(1.4, 0, 1.4, 3, 1, 3)));
		var corpse = mock(Remains.class);
		when(corpse.isAlive()).thenReturn(true);
		when(corpse.getHealth()).thenReturn(7F);
		assertTrue(SweeperCleanup.process(level, mob, corpse));
		verify(corpse).setHealth(2F);
		verify(mob).heal(5F);
		when(mob.challenge()).thenReturn(UUID.randomUUID());
		assertFalse(SweeperCleanup.process(level, mob, corpse));
		verify(mob, times(1)).heal(anyFloat());
	}

	@Test void insufficientBiomassNeverConsumesAnotherSweepersRemains() {
		var corpse = mock(Remains.class);
		when(corpse.isAlive()).thenReturn(true);
		when(corpse.represents(Sweeper.TYPE.get())).thenReturn(true);
		when(corpse.getMaxHealth()).thenReturn(25F);
		mob.setBiomass(2);
		assertFalse(SweeperCleanup.process(level, mob, corpse));
		verify(corpse, never()).setHealth(anyFloat());
		verify(corpse, never()).discard();
		assertEquals(2F, mob.biomass());
	}

	@Test void biomassAbsorbsOnceAndRegenWaitsFortyTicks() {
		mob.setBiomass(50);
		assertEquals(25, mob.biomass());
		assertEquals(0, damage(5));
		verify(mob).setTarget(attacker);
		mob.recover(139);
		verify(mob, never()).setHealth(anyFloat());
		mob.recover(140);
		verify(mob).setHealth(10.0625F);
		assertEquals(19.9375F, mob.biomass());
		assertEquals(0.0625F, damage(20));
		assertEquals(0, mob.biomass());
	}

	@Test void challengeMembersKeepTheirRouteAndInvalidBalancesAreCleared() {
		when(mob.challenge()).thenReturn(UUID.randomUUID());
		mob.setBiomass(Float.NaN);
		assertEquals(8, damage(8));
		verify(mob, never()).setTarget(any());
		mob.setBiomass(1);
		when(mob.getHealth()).thenReturn(24.99F);
		mob.recover(200);
		verify(mob).setHealth(25F);
		assertEquals(0.99F, mob.biomass(), 0.00001F);
	}
}
