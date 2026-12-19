package org.unitego.containment;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.junit.jupiter.api.Test;
import org.unitego.containment.Challenges.Run;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChallengesTest {
	private final FacilityLedger ledger = new FacilityLedger();
	private final UUID owner = UUID.randomUUID();
	private final UUID facility = ledger.create(owner);
	private final UUID id = UUID.randomUUID();
	private final ChallengeRoute route = ChallengeRoute.create(Level.OVERWORLD, BlockPos.ZERO, Direction.EAST, Mode.TRACE);
	private final Run trace = new Run(owner, facility, 0, Mode.TRACE, route, Mode.TRACE.defaults, 1200, 1000, 19);

	private CompoundTag savedTrace() {
		return Codec.unboundedMap(UUIDUtil.STRING_CODEC, Run.CODEC).encodeStart(NbtOps.INSTANCE, Map.of(id, trace))
				.getOrThrow().asCompound().orElseThrow();
	}

	@Test void malformedEntriesCannotEraseAnotherRunOrPublishAnInvalidWave() {
		var saved = savedTrace();
		var good = saved.getCompoundOrEmpty(id.toString());
		saved.put("bad-id", good.copy());
		saved.put(new UUID(0, 0).toString(), good.copy());
		var missing = good.copy();
		missing.remove("owner");
		saved.put(UUID.randomUUID().toString(), missing);
		var unknown = good.copy();
		unknown.putString("mode", "unknown");
		saved.put(UUID.randomUUID().toString(), unknown);
		for (int count : new int[]{0, 21}) {
			var invalid = good.copy();
			invalid.putInt("spawned", count);
			saved.put(UUID.randomUUID().toString(), invalid);
		}
		for (long next : new long[]{99, 1300}) {
			var invalid = good.copy();
			invalid.putLong("next", next);
			saved.put(UUID.randomUUID().toString(), invalid);
		}
		var start = route.start().pos();
		for (var via : new BlockPos[]{start, start.offset(33, 0, 32), route.end().east(65)}) {
			var invalid = good.copy();
			invalid.getCompoundOrEmpty("route").store("via", BlockPos.CODEC, via);
			saved.put(UUID.randomUUID().toString(), invalid);
		}
		var original = saved.copy();
		var restored = Challenges.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertEquals(original, saved);
		assertFalse(restored.isDirty());
		assertEquals(trace, restored.run(id));
		assertFalse(restored.run(id).active(ledger, 899));
		assertTrue(restored.run(id).active(ledger, 900));
		assertEquals(savedTrace(), Challenges.CODEC.encodeStart(NbtOps.INSTANCE, restored).getOrThrow());
	}

	@Test void archiveSurvivesNewShiftsButOrdealRequiresItsOriginalActiveShift() {
		assertTrue(ledger.begin(owner, facility, 100));
		long revision = ledger.shiftRevision(facility);
		assertTrue(ledger.schedule(facility, UUID.randomUUID(), 2400));
		assertTrue(ledger.markOrdeal(owner, facility, revision, 1));
		var rules = new ChallengeRules(true, 6000, 128, 1, 10, 100, 1, 0);
		var path = ChallengeRoute.create(Level.OVERWORLD, BlockPos.ZERO, Direction.NORTH, Mode.ORDEAL);
		var ordeal = new Run(owner, facility, revision, Mode.ORDEAL, path, rules, 6000, 100, 1);
		var ordealId = UUID.randomUUID();
		var saved = savedTrace();
		saved.store(ordealId.toString(), Run.CODEC, ordeal);
		var restored = Challenges.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(restored.run(ordealId).active(ledger, 1000));
		assertTrue(ledger.terminate(owner, facility, 0));
		assertFalse(restored.run(ordealId).active(ledger, 1000));
		assertTrue(ledger.begin(owner, facility, 100));
		assertFalse(restored.run(ordealId).active(ledger, 1000));
		assertTrue(restored.run(id).active(ledger, 1000));
	}

	@Test void tickRejectsUnverifiedAccountsAndResumesOnlyTheLastUnspentSlotAfterRestart() {
		var server = mock(MinecraftServer.class);
		var level = mock(ServerLevel.class);
		var storage = mock(SavedDataStorage.class);
		var players = mock(PlayerList.class);
		var border = mock(WorldBorder.class);
		doReturn(level).when(server).overworld();
		doReturn(level).when(server).getLevel(Level.OVERWORLD);
		doReturn(players).when(server).getPlayerList();
		when(level.getDataStorage()).thenReturn(storage);
		when(level.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		doReturn(ledger).when(storage).computeIfAbsent(any());
		var saved = savedTrace();
		var wrongOwner = UUID.randomUUID();
		var missingFacility = UUID.randomUUID();
		var futureShift = UUID.randomUUID();
		saved.store(wrongOwner.toString(), Run.CODEC,
				new Run(UUID.randomUUID(), facility, 0, Mode.TRACE, route, trace.rules(), 1200, 1000, 19));
		saved.store(missingFacility.toString(), Run.CODEC,
				new Run(owner, UUID.randomUUID(), 0, Mode.TRACE, route, trace.rules(), 1200, 1000, 19));
		saved.store(futureShift.toString(), Run.CODEC,
				new Run(owner, facility, 1, Mode.TRACE, route, trace.rules(), 1200, 1000, 19));
		var state = Challenges.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		doReturn(state).when(storage).get(any());
		var event = new ServerTickEvent.Post(() -> true, server);
		var mob = mock(Sweeper.class);
		try (var spawns = mockStatic(Sweeper.class)) {
			spawns.when(() -> Sweeper.spawn(level, id, trace, 0)).thenReturn(mob);
			when(level.getGameTime()).thenReturn(1000L);
			Challenges.tick(event);
			assertNull(state.run(wrongOwner));
			assertNull(state.run(missingFacility));
			assertNull(state.run(futureShift));
			assertEquals(trace, state.run(id));
			spawns.verifyNoInteractions();
			when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
			when(level.getGameTime()).thenReturn(1020L);
			Challenges.tick(event);
			assertEquals(20, state.run(id).spawned());
			assertEquals(1120, state.run(id).next());
			var snapshot = Challenges.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
			var restarted = Challenges.CODEC.parse(NbtOps.INSTANCE, snapshot).getOrThrow();
			doReturn(restarted).when(storage).get(any());
			when(level.getGameTime()).thenReturn(1120L);
			Challenges.tick(event);
			assertEquals(state.run(id), restarted.run(id));
			assertFalse(restarted.isDirty());
			when(level.getGameTime()).thenReturn(1200L);
			Challenges.tick(event);
			assertNull(restarted.run(id));
			assertTrue(restarted.isDirty());
			spawns.verify(() -> Sweeper.spawn(level, id, trace, 0));
			spawns.verifyNoMoreInteractions();
		}
	}
}
