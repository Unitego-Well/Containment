package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.containment.Challenges.Run;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChallengeTargetsTest {
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final SavedDataStorage storage = mock(SavedDataStorage.class);
	private final FacilityLedger ledger = new FacilityLedger();
	private final UUID owner = UUID.randomUUID();
	private final UUID facility = ledger.create(owner);
	private final UUID archive = UUID.randomUUID();
	private final ChallengeRoute route = ChallengeRoute.create(Level.OVERWORLD, BlockPos.ZERO, Direction.EAST, Mode.MEMORY);
	private final Map<UUID, LivingEntity> loaded = new HashMap<>();
	private final List<LivingEntity> candidates = new ArrayList<>();
	private final ServerTickEvent.Post event = new ServerTickEvent.Post(() -> true, server);
	private final ChallengeRules rules = new ChallengeRules(true, 1200, 16, 1, 1, 23, 1, 0);
	private final Run memory = new Run(owner, facility, 0, Mode.MEMORY, route, rules, 1200, 23, 1);
	private Challenges state = new Challenges(Map.of(archive, memory));
	private MockedStatic<Sweeper> spawns;
	private boolean rejectSpawn;
	private long now;

	@BeforeEach void setup() {
		doReturn(level).when(server).overworld();
		doReturn(level).when(server).getLevel(Level.OVERWORLD);
		doReturn(List.of(level)).when(server).getAllLevels();
		doReturn(mock(PlayerList.class)).when(server).getPlayerList();
		when(level.getServer()).thenReturn(server);
		when(level.dimension()).thenReturn(Level.OVERWORLD);
		when(level.getGameTime()).thenAnswer(call -> now);
		when(level.getDataStorage()).thenReturn(storage);
		when(storage.get(Challenges.TYPE)).thenAnswer(call -> state);
		when(storage.computeIfAbsent(Challenges.TYPE)).thenAnswer(call -> state);
		doReturn(ledger).when(storage).computeIfAbsent(FacilityLedger.TYPE);
		var border = mock(WorldBorder.class);
		when(level.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(AABB.class))).thenReturn(candidates);
		when(level.getEntity(any(UUID.class))).thenAnswer(call -> loaded.get(call.getArgument(0)));
		spawns = mockStatic(Sweeper.class);
		spawns.when(() -> Sweeper.spawn(eq(level), any(), any(), any(), anyInt())).thenAnswer(call -> {
			if (rejectSpawn) return null;
			LivingEntity target = call.getArgument(3);
			var member = mock(Sweeper.class);
			var id = UUID.randomUUID();
			when(member.level()).thenReturn(level);
			when(member.getUUID()).thenReturn(id);
			when(member.isAlive()).thenReturn(true);
			doReturn(call.<UUID>getArgument(1)).when(member).challenge();
			doReturn(target.getUUID()).when(member).challengeTarget();
			when(member.bindTarget(target, call.<Run>getArgument(2).mode())).thenReturn(true);
			doAnswer(discard -> {
				loaded.remove(id);
				return null;
			}).when(member).discard();
			loaded.put(id, member);
			return member;
		});
	}

	@AfterEach void close() { spawns.close(); }

	private <T extends LivingEntity> T target(Class<T> type, float health, int station) {
		var target = mock(type);
		var id = UUID.randomUUID();
		when(target.getUUID()).thenReturn(id);
		when(target.level()).thenReturn(level);
		when(target.position()).thenReturn(Vec3.atBottomCenterOf(route.start().pos().east(station)));
		when(target.isAlive()).thenReturn(true);
		when(target.isAttackable()).thenReturn(true);
		when(target.attackable()).thenReturn(true);
		when(target.getMaxHealth()).thenReturn(health);
		loaded.put(id, target);
		candidates.add(target);
		return target;
	}

	private List<Sweeper> members(LivingEntity target) {
		return loaded.values().stream().filter(Sweeper.class::isInstance).map(Sweeper.class::cast)
				.filter(mob -> target.getUUID().equals(mob.challengeTarget())).toList();
	}

	private void tick(int count) {
		for (int index = 0; index < count; index++) {
			now++;
			Challenges.tick(event);
		}
	}

	private void restart() {
		var snapshot = Challenges.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
		state = Challenges.CODEC.parse(NbtOps.INSTANCE, snapshot).getOrThrow();
	}

	@Test void rejectedAdmissionReleasesTheReservationForAnOldMemberWithOnlyItsEventId() {
		var target = target(LivingEntity.class, 20, 6);
		restart();
		rejectSpawn = true;
		assertNull(state.targets.first(level, archive, memory));
		var member = mock(Sweeper.class);
		var id = UUID.randomUUID();
		when(member.getUUID()).thenReturn(id);
		when(member.challenge()).thenReturn(archive);
		when(member.isAlive()).thenReturn(true);
		doAnswer(call -> {
			loaded.remove(id);
			return null;
		}).when(member).discard();
		when(member.bindTarget(target, Mode.MEMORY)).thenAnswer(call -> {
			doReturn(target.getUUID()).when(member).challengeTarget();
			return true;
		});
		loaded.put(id, member);
		assertTrue(state.targets.restore(level, state.run(archive), member));
		rejectSpawn = false;
		tick(46);
		assertEquals(List.of(member), members(target));
		when(target.position()).thenReturn(new Vec3(8, 0, 50));
		tick(1);
		verify(member).discard();
		when(target.position()).thenReturn(Vec3.atBottomCenterOf(route.end()));
		tick(1);
		assertEquals(1, members(target).size());
		assertNotSame(member, members(target).getFirst());
	}

	@Test void initialSlotsCoverBothPlayersAndAnotherLivingTargetBeforeCombat() {
		var first = target(ServerPlayer.class, 20, 2);
		var second = target(ServerPlayer.class, 20, 6);
		var other = target(LivingEntity.class, 120, 10);
		var spectator = target(ServerPlayer.class, 20, 1);
		when(spectator.isSpectator()).thenReturn(true);
		var creative = target(ServerPlayer.class, 20, 1);
		when(creative.isCreative()).thenReturn(true);
		var far = target(LivingEntity.class, 20, 1);
		when(far.position()).thenReturn(new Vec3(10, 0, 40));
		tick(100);
		assertEquals(1, members(first).size());
		assertEquals(1, members(second).size());
		assertEquals(1, members(other).size());
		assertTrue(members(spectator).isEmpty());
		assertTrue(members(creative).isEmpty());
		assertTrue(members(far).isEmpty());
		state.targets.engage(members(first).getFirst());
		state.targets.engage(members(other).getFirst());
		tick(46);
		assertEquals(2, members(first).size());
		assertEquals(1, members(second).size());
		assertEquals(3, members(other).size());
		assertEquals(3, ChallengeTargets.maximumQuota(100));
		assertEquals(11, ChallengeTargets.maximumQuota(440));
		when(other.getMaxHealth()).thenReturn(20F);
		when(first.isSpectator()).thenReturn(true);
		tick(1);
		assertEquals(2, members(other).size());
		assertTrue(members(first).isEmpty());
	}

	@Test void savedCombatClockResumesOnlyWhenBothSidesHaveLoaded() {
		var target = target(LivingEntity.class, 160, 2);
		tick(1);
		var member = members(target).getFirst();
		state.targets.engage(member);
		tick(11);
		restart();
		loaded.remove(target.getUUID());
		candidates.clear();
		tick(30);
		loaded.put(target.getUUID(), target);
		candidates.add(target);
		loaded.remove(member.getUUID());
		tick(30);
		assertTrue(members(target).isEmpty());
		loaded.put(member.getUUID(), member);
		assertTrue(state.targets.restore(level, state.run(archive), member));
		verify(member, times(2)).bindTarget(target, Mode.MEMORY);
		tick(11);
		assertEquals(List.of(member), members(target));
		tick(1);
		assertEquals(2, members(target).size());
		state.targets.release(member, true);
		state.targets.release(member, true);
		loaded.remove(member.getUUID());
		tick(2);
		assertEquals(3, members(target).size());
		tick(20);
		assertEquals(3, members(target).size());
		tick(1);
		assertEquals(4, members(target).size());
	}

	@Test void overlappingArchivesShareTheirClockAndOrdealsShareTheHealthLimit() {
		assertTrue(ledger.begin(owner, facility, 100));
		assertTrue(ledger.schedule(facility, UUID.randomUUID(), 2400));
		var shift = ledger.shiftRevision(facility);
		assertTrue(ledger.markOrdeal(owner, facility, shift, 1));
		var otherFacility = ledger.create(owner);
		var overlap = new Run(owner, otherFacility, 0, Mode.MEMORY, route, rules, 1200, 23, 1);
		var ordeal = new Run(owner, facility, shift, Mode.ORDEAL, route, rules, 1200, 23, 1);
		var ordealId = UUID.randomUUID();
		state = new Challenges(Map.of(archive, memory, UUID.randomUUID(), overlap, ordealId, ordeal));
		var target = target(LivingEntity.class, 20, 2);
		tick(2);
		var pair = members(target);
		assertEquals(2, pair.size());
		assertEquals(1, pair.stream().filter(member -> ordealId.equals(member.challenge())).count());
		pair.forEach(state.targets::engage);
		tick(23);
		assertEquals(2, members(target).size());
		assertTrue(ledger.terminate(owner, facility, 0));
		tick(1);
		assertNull(state.run(ordealId));
		assertEquals(2, members(target).size());
		assertTrue(members(target).stream().noneMatch(member -> ordealId.equals(member.challenge())));
		when(target.isAlive()).thenReturn(false);
		tick(1);
		assertTrue(members(target).isEmpty());
	}
}
