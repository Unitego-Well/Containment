package org.unitego.containment;

import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.containment.WorkRisk;
import org.unitego.seedoflight.api.virtue.Virtues;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FacilityLedgerTest {
	private static final Identifier SPECIES = Identifier.parse("example:creature");
	private static final Identifier TYPE = Identifier.parse("example:work");
	private static final Identifier FIRST = Identifier.parse("example:observe");
	private static final Identifier LAST = Identifier.parse("example:research");
	private static final Identifier RECIPE = Identifier.parse("example:recipe");
	private static final WorkProgram PROGRAM = new WorkProgram(10, Map.of(TYPE, 1.0), List.of(
			new WorkProgram.Stage(FIRST, 5, List.of()), new WorkProgram.Stage(LAST, 25, List.of(RECIPE))), 2, 3, true);
	private final FacilityLedger ledger = new FacilityLedger();
	private final UUID owner = UUID.randomUUID();
	private final UUID facility = ledger.create(owner);
	private final UUID unit = UUID.randomUUID();
	private final WorkQueue queue = new WorkQueue();
	private final RandomSource random = RandomSource.create(7);

	@Test void growthCreditsOnlySettledBoxesAndRefreshesTheWorkersOwnAttributes() {
		ledger.begin(owner, facility, 10);
		var world = mock(ServerLevel.class);
		for (LivingEntity worker : List.of(mock(ServerPlayer.class), mock(Employee.class))) {
			var temperance = new AttributeInstance(CombatAttributes.TEMPERANCE, ignored -> {});
			var success = new AttributeInstance(CombatAttributes.WORK_SUCCESS, ignored -> {});
			var speed = new AttributeInstance(CombatAttributes.WORK_SPEED, ignored -> {});
			when(worker.level()).thenReturn(world);
			when(worker.getAttribute(CombatAttributes.TEMPERANCE)).thenReturn(temperance);
			when(worker.getAttribute(CombatAttributes.WORK_SUCCESS)).thenReturn(success);
			when(worker.getAttribute(CombatAttributes.WORK_SPEED)).thenReturn(speed);
			var job = growthSession(3);
			assertTrue(queue.start(ledger, job));
			for (int tick = 0; tick < 140; tick++) queue.tick(ledger, job, SiteStatus.ACTIVE, 0, 0, random, worker);
			assertFalse(queue.tick(ledger, job, SiteStatus.LEFT, 0, 0, random, worker));
			assertFalse(queue.tick(ledger, job, SiteStatus.LEFT, 0, 0, random, worker));
			Virtues.refresh(worker);
			assertEquals(1.5, temperance.getBaseValue());
			assertEquals(0.75, success.getValue());
			assertEquals(1.5, speed.getValue());
			var cancelled = growthSession(3);
			assertTrue(queue.start(ledger, cancelled));
			for (int tick = 0; tick < 140; tick++) queue.tick(ledger, cancelled, SiteStatus.ACTIVE, 0, 0, random, worker);
			assertTrue(queue.cancel(owner, facility, unit));
			assertFalse(queue.tick(ledger, cancelled, SiteStatus.LEFT, 0, 0, random, worker));
			assertEquals(1.5, temperance.getBaseValue());
			int[] limits = {30, 45, 65, 85, 101};
			for (int rating = 1; rating <= 5; rating++) {
				double limit = limits[rating - 1];
				temperance.setBaseValue(limit - 1);
				var full = growthSession(rating);
				assertTrue(queue.start(ledger, full));
				for (int tick = 0; tick < 280; tick++) queue.tick(ledger, full, SiteStatus.ACTIVE, 0, 0, random, worker);
				assertEquals(limit - 1 + rating / limit, temperance.getBaseValue(), 1e-9);
			}
		}
	}

	private WorkQueue.Session growthSession(int rating) {
		var type = WorkOpportunity.ATTACHMENT;
		var program = new WorkProgram(10, Map.of(type, 1D), List.of(), 1, 1, true, new WorkRisk(0, false, Map.of(), rating));
		return new WorkQueue.Session(owner, owner, Level.OVERWORLD, new Assignment(facility, unit, 1, SPECIES, type),
				program, (entity, id, claim) -> SiteStatus.ACTIVE);
	}

	@Test void birdEventRequiresOneDimensionAndPaysOnceAfterRestart() {
		var book = ledger.incidents(facility);
		var home = GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO);
		var away = GlobalPos.of(Level.NETHER, BlockPos.ZERO);
		var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
		for (int index = 0; index < 3; index++) book.breach(ids.get(index), new IncidentBook.Breach(ids.get(index),
				IncidentBook.BIRDS.get(index), index == 2 ? away : home, 0));
		assertEquals(0, book.remaining());
		book.breach(ids.getLast(), new IncidentBook.Breach(ids.getLast(), IncidentBook.BIRDS.getLast(), home, 0));
		assertEquals(3, book.remaining());
		ledger.suppress(facility, ids.getFirst(), 41);
		ledger.suppress(facility, ids.getFirst(), 41);
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertEquals(2, restored.incidents(facility).remaining());
		for (var id : ids) restored.suppress(facility, id, 41);
		assertEquals(0, restored.incidents(facility).remaining());
		assertEquals(41, restored.progress(owner, facility, IncidentBook.APOCALYPSE).orElseThrow().researchPoints());
	}

	@Test void blessingsAndSwanCooldownSurviveCodecRoundTrip() {
		var book = ledger.incidents(facility);
		book.breach(unit, new IncidentBook.Breach(unit, IncidentBook.SWAN, GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO), 0));
		assertTrue(book.retaliate(unit, 100, 40));
		assertFalse(book.bless(unit, owner, 2));
		assertFalse(book.bless(unit, owner, 2));
		var saved = IncidentBook.CODEC.encodeStart(NbtOps.INSTANCE, book).getOrThrow();
		var restored = IncidentBook.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertFalse(restored.retaliate(unit, 139, 40));
		assertTrue(restored.retaliate(unit, 140, 40));
		assertTrue(restored.bless(unit, UUID.randomUUID(), 2));
	}

	@Test void emergencyRecallRestoresOnlyTheMatchingCoreAndInvalidatesOldSuppression() {
		var book = ledger.incidents(facility);
		var home = GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO);
		book.breach(unit, new IncidentBook.Breach(unit, IncidentBook.SWAN, home, 0));
		book.recallAll(410);
		var saved = IncidentBook.CODEC.encodeStart(NbtOps.INSTANCE, book).getOrThrow();
		var restored = IncidentBook.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertFalse(restored.retaliate(unit, 999, 40));
		assertNull(restored.recall(unit, GlobalPos.of(Level.NETHER, BlockPos.ZERO)));
		assertEquals(410, restored.recall(unit, home).cooldown());
		assertFalse(restored.suppress(unit));
	}

	private static RoomOccupancy room(int offset) {
		var position = GlobalPos.of(offset % 2 == 0 ? Level.OVERWORLD : Level.NETHER, new BlockPos(offset, 64, 0));
		return new RoomOccupancy(new StationNode.Link(position, UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID(), 1, false);
	}

	@Test void researchDeduplicatesRoomsAndKeepsOnlyEarnedHistoryAfterRelease() {
		var first = room(0);
		var second = room(1);
		for (var entry : List.of(first, second)) {
			ledger.occupy(facility, new RoomOccupancy(entry.core(), entry.specimen(), entry.entity(),
					entry.revision(), false, Optional.of(SPECIES)));
		}
		var separate = ledger.create(owner);
		var stages = List.of(new WorkProgram.Stage(FIRST, 0, List.of()), new WorkProgram.Stage(LAST, 0, List.of(RECIPE)));
		assertEquals(List.of(SPECIES), ledger.researchSpecies(owner, facility));
		assertTrue(ledger.researchSpecies(UUID.randomUUID(), facility).isEmpty());
		assertTrue(ledger.researchSpecies(owner, separate).isEmpty());
		assertFalse(ledger.unlock(owner, separate, SPECIES, stages, FIRST));
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(restored.releaseRoom(facility, restored.occupancy(facility, first.core().unit())));
		assertTrue(restored.unlock(owner, facility, SPECIES, stages, FIRST));
		assertTrue(restored.releaseRoom(facility, restored.occupancy(facility, second.core().unit())));
		assertEquals(List.of(SPECIES), restored.researchSpecies(owner, facility));
		assertTrue(restored.unlock(owner, facility, SPECIES, stages, LAST));
		assertEquals(List.of(SPECIES), restored.blueprintSpecies(owner, facility));
		assertTrue(restored.blueprintSpecies(owner, separate).isEmpty());
		assertTrue(restored.blueprintSpecies(UUID.randomUUID(), facility).isEmpty());
	}

	@Test void admissionCountsOccupiedUnitsAcrossDimensionsAndKeepsStaleReleasesHarmless() {
		var other = ledger.create(owner);
		var spare = ledger.create(owner);
		var neighbor = UUID.randomUUID();
		var separate = ledger.create(neighbor);
		var first = room(0);
		for (int index = 0; index < 48; index++) {
			var entry = index == 0 ? first : room(index);
			var account = index < 24 ? facility : other;
			assertTrue(ledger.canAdmit(owner, account, entry, null));
			ledger.occupy(account, entry);
			if (index == 23) assertFalse(ledger.canAdmit(owner, facility, room(49), null));
		}
		assertFalse(ledger.canAdmit(owner, spare, room(50), null));
		assertTrue(ledger.canAdmit(neighbor, separate, room(51), null));
		assertFalse(ledger.canAdmit(owner, separate, room(52), null));
		var changed = new RoomOccupancy(first.core(), first.specimen(), UUID.randomUUID(), 2, false);
		assertTrue(ledger.canAdmit(owner, facility, changed, null));
		ledger.occupy(facility, changed);
		assertFalse(ledger.releaseRoom(facility, first));
		assertFalse(ledger.canAdmit(owner, spare, room(53), null));
		assertTrue(ledger.releaseRoom(facility, changed));
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(restored.canAdmit(owner, spare, room(54), null));
		assertEquals(changed.release(), restored.occupancy(facility, first.core().unit()));
		assertFalse(restored.canAdmit(owner, facility, first, null));
	}

	@Test void unloadedBreachRetirementRequiresItsExactIdentityAndSurvivesRestart() {
		var first = room(0);
		var escaped = new RoomOccupancy(first.core(), first.specimen(), first.entity(), 2, false);
		var claim = new WildClaims.Claim(facility, SPECIES, first.entity(), 1, false, 0, Optional.empty(), Optional.empty());
		var breach = new IncidentBook.Breach(first.specimen(), SPECIES, first.core().position(), 0);
		ledger.incidents(facility).breach(first.entity(), breach);
		assertNull(ledger.retireShell(facility, first.specimen(), claim));
		ledger.suppress(facility, first.entity(), 0);
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		var book = restored.incidents(facility);
		assertFalse(book.consumeRetirement(new RoomOccupancy(room(1).core(), first.specimen(), first.entity(), 2, false)));
		assertTrue(book.consumeRetirement(escaped));
		assertFalse(book.consumeRetirement(escaped));
		assertTrue(restored.restoreRoom(owner, facility, escaped));
		assertNull(restored.retireShell(facility, first.specimen(), claim));
		book.breach(first.entity(), breach);
		assertEquals(escaped, restored.retireShell(facility, first.specimen(), claim));
		assertTrue(restored.occupancy(facility, first.core().unit()).vacant());
	}

	@Test void deferredCoreDeathAndDuplicateRestorationCannotReclaimAnOldUnit() {
		var first = room(0);
		var claim = new WildClaims.Claim(facility, SPECIES, first.entity(), 1, false, 0, Optional.empty(), Optional.of(first.core()));
		assertEquals(first, ledger.retireShell(facility, first.specimen(), claim));
		assertFalse(ledger.restoreRoom(owner, facility, first));
		var current = new RoomOccupancy(first.core(), first.specimen(), first.entity(), 3, false);
		assertTrue(ledger.restoreRoom(owner, facility, current));
		assertNull(ledger.retireShell(facility, first.specimen(), claim));
		assertFalse(ledger.restoreRoom(owner, facility, new RoomOccupancy(room(1).core(), first.specimen(), first.entity(), 3, false)));
		assertEquals(current, ledger.occupancy(facility, first.core().unit()));
	}

	@Test void roomLimitsAllowRotationButBothBoundsMustMatchOneOrientation() {
		var defaults = ContainmentConfig.dimensions();
		assertTrue(defaults.accepts(new AABB(0, 0, 0, 5, 4, 5)));
		assertTrue(defaults.accepts(new AABB(0, 0, 0, 15, 10, 15)));
		assertFalse(defaults.fits(new AABB(0, 0, 0, 16, 10, 15)));
		var limits = new ContainmentConfig.Dimensions(3, 9, 4, 5, 12, 8);
		assertTrue(limits.accepts(new AABB(0, 0, 0, 11, 4, 3)));
		assertTrue(limits.fits(new AABB(0, 0, 0, 4, 2, 4)));
		assertFalse(limits.accepts(new AABB(0, 0, 0, 4, 4, 4)));
		assertFalse(limits.fits(new AABB(0, 0, 0, 9, 4, 9)));
		assertFalse(limits.accepts(new AABB(0, 0, 0, 4, 9, 9)));
		assertEquals(12123L, ContainmentConfig.shellExpiry(123));
	}

	@Test void wildSlotsUseFloorDivisionAndRejectStaleReleases() {
		var state = new WildClaims(Map.of());
		var region = WildClaims.Region.at(GlobalPos.of(Level.OVERWORLD, new BlockPos(-1, 64, -257)), SPECIES);
		assertEquals(-1, region.gridX());
		assertEquals(-2, region.gridZ());
		var claim = new WildClaims.Claim(facility, SPECIES, UUID.randomUUID(), 7, true, 200, Optional.of(region), Optional.empty());
		assertTrue(state.insert(unit, claim));
		var newer = new WildClaims.Claim(facility, SPECIES, UUID.randomUUID(), 8, false, 0, Optional.of(region), Optional.empty());
		assertFalse(state.insert(UUID.randomUUID(), newer));
		assertFalse(state.remove(unit, newer));
		assertEquals(claim, state.find(unit, 199));
		assertNull(state.find(unit, 200));
		assertTrue(state.insert(unit, newer));
		assertFalse(state.remove(unit, claim));
		assertEquals(newer, state.find(unit, 201));
	}

	@Test void queuedWildShellRequiresTheExactSlotRevisionAndDeadline() {
		var home = GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO);
		var source = new CompoundTag();
		var accounts = new CompoundTag();
		var previous = new CompoundTag();
		var specimens = new CompoundTag();
		var shell = new CompoundTag();
		shell.putString("state", "WILD_EGG_SHELL");
		shell.putBoolean("pending_shell_spawn", true);
		shell.store("definition", Identifier.CODEC, SPECIES);
		shell.store("last_position", GlobalPos.CODEC, home);
		shell.putLong("claim_version", 17);
		shell.putLong("wild_shell_expire_game_time", 1200);
		specimens.put(unit.toString(), shell);
		previous.put("specimens", specimens);
		previous.store("supervisor", UUIDUtil.CODEC, owner);
		accounts.put(facility.toString(), previous);
		source.put("facilities", accounts);
		var slot = new CompoundTag();
		slot.store("specimen_id", UUIDUtil.CODEC, unit);
		slot.store("region", WildClaims.Region.CODEC, WildClaims.Region.at(home, SPECIES));
		slot.putLong("claim_version", 16);
		slot.putLong("shell_expire_game_time", 1200);
		var claims = new WildClaims(Map.of());
		source.store("wild_slots", CompoundTag.CODEC.listOf(), List.of(slot));
		assertTrue(new LegacyFacilities(source).deliveries(claims, 1).isEmpty());
		slot.putLong("claim_version", 17);
		source.store("wild_slots", CompoundTag.CODEC.listOf(), List.of(slot));
		var before = source.copy();
		var legacy = new LegacyFacilities(source);
		assertTrue(legacy.deliveries(claims, 1200).isEmpty());
		var entry = legacy.deliveries(claims, 1199).get(unit);
		assertEquals(entry.identity(unit), claims.find(unit, 1199).entity());
		assertEquals(17, claims.find(unit, 1199).version());
		assertEquals(entry, legacy.deliveries(claims, 1199).get(unit));
		assertEquals(before, source);
		assertFalse(legacy.isDirty());
	}

	@Test void conflictingLegacyOwnersAreNotResolvedByMapOrder() {
		var accounts = new CompoundTag();
		var source = new CompoundTag();
		source.put("facilities", accounts);
		var unique = UUID.randomUUID();
		for (var id : List.of(unit, unit, unique)) {
			var account = new CompoundTag();
			account.store("supervisor", UUIDUtil.CODEC, owner);
			var record = new CompoundTag();
			record.putString("state", "DORMANT_EGG");
			record.putBoolean("pending_recovery_drop", true);
			record.store("definition", Identifier.CODEC, SPECIES);
			record.store("last_position", GlobalPos.CODEC, GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO));
			record.putLong("claim_version", 7);
			var specimens = new CompoundTag();
			specimens.put(id.toString(), record);
			account.put("specimens", specimens);
			accounts.put(UUID.randomUUID().toString(), account);
		}
		var before = source.copy();
		var legacy = new LegacyFacilities(source);
		var deliveries = legacy.deliveries(new WildClaims(Map.of()), 10);
		assertEquals(1, deliveries.size());
		assertTrue(deliveries.containsKey(unique));
		assertEquals(before, source);
		assertFalse(legacy.isDirty());
	}

	@Test void damagedOrStaleVisitsDoNotInvalidateTheAccountOrReissueExistingEggs() {
		assertTrue(ledger.begin(owner, facility, 10));
		assertTrue(ledger.convert(owner, facility, 6));
		var egg = ledger.intake(owner, facility).issue(SPECIES, -1);
		var link = room(0).core();
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow().asCompound().orElseThrow();
		var account = saved.getCompoundOrEmpty(facility.toString());
		var valid = new FacilityVisit(UUID.randomUUID(), facility, 1, link, SPECIES);
		account.store("visit", FacilityVisit.CODEC, valid);
		assertEquals(valid, FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow().visit(owner, facility));
		for (var invalid : List.of(
				new FacilityVisit(valid.id(), UUID.randomUUID(), 1, link, SPECIES),
				new FacilityVisit(valid.id(), facility, 2, link, SPECIES),
				new FacilityVisit(new UUID(0, 0), facility, 1, link, SPECIES),
				new FacilityVisit(egg.specimen(), facility, 1, link, SPECIES))) {
			account.store("visit", FacilityVisit.CODEC, invalid);
			assertNull(FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow().visit(owner, facility));
		}
		account.store("visit", FacilityVisit.CODEC, valid);
		account.getCompoundOrEmpty("visit").putString("definition", "Bad id!");
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertNull(restored.visit(owner, facility));
		assertEquals(6, restored.progress(owner, facility, SPECIES).orElseThrow().pendingEnergy());
		assertEquals(egg, restored.intake(owner, facility).egg(egg.specimen()));
		account.putString("visit", "damaged");
		assertNull(FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow().visit(owner, facility));
	}

	@Test void legacyVisitRequiresTheOriginalBindingAndCannotReturnAfterRejection() {
		var id = UUID.randomUUID();
		var account = new CompoundTag();
		account.store("supervisor", UUIDUtil.CODEC, owner);
		account.putBoolean("shift_active", true);
		account.putLong("energy_target", 12);
		account.putLong("pending_shift_energy", 4);
		account.putLong("settled_energy", 9);
		account.put("research", new CompoundTag());
		var visit = new CompoundTag();
		visit.store("id", UUIDUtil.CODEC, id);
		visit.store("unit", UUIDUtil.CODEC, unit);
		visit.store("definition", Identifier.CODEC, SPECIES);
		var intake = new CompoundTag();
		intake.put("visit", visit);
		account.put("intake", intake);
		var source = new CompoundTag();
		var units = new CompoundTag();
		var binding = new CompoundTag();
		var position = GlobalPos.of(Level.OVERWORLD, BlockPos.ZERO);
		binding.store("position", GlobalPos.CODEC, position);
		units.put(unit.toString(), binding);
		source.put("units", units);
		binding.store("facility", UUIDUtil.CODEC, UUID.randomUUID());
		assertTrue(new LegacyFacilities(source).visit(facility, account).isEmpty());
		binding.store("facility", UUIDUtil.CODEC, facility);
		var legacy = new LegacyFacilities(source);
		var imported = new FacilityLedger();
		var tools = new ToolPrograms(key -> Optional.empty());
		assertTrue(imported.importAccount(facility, owner, account, tools, legacy));
		assertEquals(new FacilityVisit(id, facility, 0, new StationNode.Link(position, unit), SPECIES), imported.visit(owner, facility));
		assertTrue(imported.rejectVisit(owner, facility, id));
		assertTrue(imported.importAccount(facility, owner, account, tools, legacy));
		assertNull(imported.visit(owner, facility));
		assertFalse(legacy.isDirty());
	}

	@Test void ordealIsBoundToOneShiftAndRemainsConsumedAcrossRestart() {
		assertTrue(ledger.begin(owner, facility, 100));
		long revision = ledger.shiftRevision(facility);
		assertTrue(ledger.schedule(facility, unit, 2400));
		assertFalse(ledger.eligible(owner, facility, 2));
		assertFalse(ledger.markOrdeal(UUID.randomUUID(), facility, revision, 1));
		assertTrue(ledger.markOrdeal(owner, facility, revision, 1));
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow()).getOrThrow();
		assertEquals(revision, restored.shiftRevision(facility));
		assertFalse(restored.eligible(owner, facility, 1));
		assertTrue(restored.terminate(owner, facility, 0));
		assertTrue(restored.begin(owner, facility, 100));
		assertFalse(restored.eligible(owner, facility, 1));
		assertTrue(restored.schedule(facility, unit, 2400));
		assertFalse(restored.markOrdeal(owner, facility, revision, 1));
		assertTrue(restored.eligible(owner, facility, 1));
	}

	@Test void archiveRoutesRejectUnavailableIntermediateBlocksAndPersistTheRuleSnapshot() {
		var route = ChallengeRoute.create(Level.OVERWORLD, BlockPos.ZERO, Direction.EAST, Mode.TRACE);
		assertEquals(new BlockPos(2, 0, 0), route.start().pos());
		assertEquals(new BlockPos(12, 0, 4), route.via());
		assertEquals(new BlockPos(24, 0, 4), route.end());
		assertFalse(route.available(pos -> pos.getX() != 17));
		var run = new Challenges.Run(owner, facility, 0, Mode.TRACE, route, Mode.TRACE.defaults, 1200, 100, 2);
		assertEquals(run, Challenges.Run.CODEC.parse(NbtOps.INSTANCE, Challenges.Run.CODEC.encodeStart(NbtOps.INSTANCE, run).getOrThrow()).getOrThrow());
		assertEquals(18, run.remaining());
		assertTrue(run.active(ledger, 1199));
		assertFalse(run.active(ledger, 1200));
	}

	private WorkQueue.Session session(UUID worker, UUID target) {
		return new WorkQueue.Session(owner, worker, Level.OVERWORLD, new Assignment(facility, target, 1, SPECIES, TYPE),
				PROGRAM, (entity, id, claim) -> SiteStatus.ACTIVE);
	}

	@Test
	void relocationStoresThePayloadOnlyOnTheServerAndRejectsReplay() {
		var intake = new Intake();
		var data = new CompoundTag();
		data.putInt("Phase", 3);
		var egg = intake.seal(SPECIES, unit, 5, data, 1234);
		assertNotNull(egg);
		data.putInt("Phase", 1);
		assertNull(intake.seal(SPECIES, unit, 6, data, 2345));
		var saved = Intake.CODEC.encodeStart(NbtOps.INSTANCE, intake).getOrThrow().asCompound().orElseThrow();
		var old = saved.copy();
		old.remove("migration_deadlines");
		var previous = Intake.CODEC.parse(NbtOps.INSTANCE, old).getOrThrow();
		assertEquals(egg, previous.egg(unit));
		assertEquals(3, previous.snapshot(egg).getIntOr("Phase", -1));
		assertEquals(-1, previous.migrationDeadline(unit, -1));
		var restored = Intake.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(restored.consume(egg));
		assertEquals(3, restored.snapshot(egg).getIntOr("Phase", -1));
		assertEquals(1234, restored.migrationDeadline(unit, 0));
		restored.restore(egg);
		assertTrue(restored.consume(egg));
		restored.finish(egg);
		assertNull(restored.snapshot(egg));
		assertEquals(0, restored.migrationDeadline(unit, 0));
		assertFalse(restored.consume(egg));
	}

	@Test
	void paidSelectionsSurviveReloadAndEggCopiesCannotBeRedeemedTwice() {
		assertTrue(ledger.begin(owner, facility, 30));
		assertTrue(ledger.convert(owner, facility, 90));
		assertTrue(ledger.settle(owner, facility));
		assertFalse(ledger.extract(owner, facility, List.of(SPECIES, SPECIES), 30));
		assertTrue(ledger.extract(owner, facility, List.of(SPECIES, TYPE), 30));
		assertFalse(ledger.extract(owner, facility, List.of(TYPE), 30));
		assertEquals(60, ledger.progress(owner, facility, SPECIES).orElseThrow().settledEnergy());
		assertTrue(ledger.refundMissing(owner, facility, List.of(TYPE)));
		assertFalse(ledger.refundMissing(owner, facility, List.of(TYPE)));
		assertTrue(ledger.extract(owner, facility, List.of(SPECIES), 30));
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow()).getOrThrow();
		assertNull(restored.intake(UUID.randomUUID(), facility));
		var intake = restored.intake(owner, facility);
		assertNull(intake.issue(SPECIES, intake.revision() - 1));
		assertNull(intake.issue(TYPE, intake.revision()));
		var egg = intake.issue(SPECIES, intake.revision());
		assertNotNull(egg);
		assertNull(intake.issue(SPECIES, intake.revision()));
		var copy = Intake.Egg.CODEC.parse(NbtOps.INSTANCE, Intake.Egg.CODEC.encodeStart(NbtOps.INSTANCE, egg).getOrThrow()).getOrThrow();
		assertTrue(intake.consume(egg));
		assertFalse(intake.consume(copy));
		assertEquals(60, restored.progress(owner, facility, SPECIES).orElseThrow().settledEnergy());
	}

	@Test
	void spendingResearchNeverResetsObservationLimitAndRewindSkipsExpiredDeadlines() {
		assertTrue(ledger.begin(owner, facility, 16, 100));
		assertTrue(ledger.observe(owner, facility, SPECIES));
		assertTrue(ledger.unlock(owner, facility, SPECIES, List.of(new WorkProgram.Stage(FIRST, 1, List.of())), FIRST));
		assertTrue(ledger.observe(owner, facility, SPECIES));
		assertFalse(ledger.schedule(facility, unit, 2499));
		assertTrue(ledger.schedule(facility, unit, 2500));
		var other = UUID.randomUUID();
		assertFalse(ledger.schedule(facility, other, 2500));
		assertTrue(ledger.schedule(facility, other, 4900));
		var nbt = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, nbt).getOrThrow();
		assertFalse(restored.observe(owner, facility, SPECIES));
		assertEquals(1, restored.progress(owner, facility, SPECIES).orElseThrow().researchPoints());
		assertEquals(0, restored.progress(owner, facility, SPECIES).orElseThrow().pendingEnergy());
		assertFalse(restored.rewind(UUID.randomUUID(), facility, 5000));
		assertTrue(restored.rewind(owner, facility, 5000));
		assertEquals(3700, restored.deadline(facility, unit));
		assertEquals(0, restored.deadline(facility, other));
		assertFalse(restored.rewind(owner, facility, 5000));
		assertTrue(restored.terminate(owner, facility, 0));
		assertEquals(0, restored.deadline(facility, unit));
	}

	@Test
	void opportunitiesRespectBeatWidthAndSpeedChanges() {
		var clock = new WorkClock(280);
		var beat = Identifier.parse("lobecorp:attachment");
		for (int tick = 0; tick < 50; tick++) clock.advance(280);
		assertEquals(0, WorkOpportunity.window(clock, 4, WorkOpportunity.INSIGHT));
		assertEquals(-1, WorkOpportunity.window(clock, 4, beat));
		for (int tick = 0; tick < 20; tick++) clock.advance(280);
		assertEquals(0, WorkOpportunity.window(clock, 4, beat));
		for (int tick = 0; tick < 6; tick++) clock.advance(200);
		assertEquals(-1, WorkOpportunity.window(clock, 4, beat));
		assertEquals(0, WorkOpportunity.window(clock, 4, WorkOpportunity.REPRESSION));
	}

	@Test
	void preservesEnergyAndOrderedResearchAcrossNbtReload() {
		var stranger = UUID.randomUUID();
		assertFalse(ledger.begin(stranger, facility, 1));
		assertFalse(ledger.begin(owner, facility, 0));
		assertTrue(ledger.begin(owner, facility, 20));
		assertFalse(ledger.begin(owner, facility, 10));
		assertFalse(ledger.award(owner, facility, SPECIES, PROGRAM, 11));
		assertTrue(ledger.award(owner, facility, SPECIES, PROGRAM, 10));
		assertFalse(ledger.unlock(stranger, facility, SPECIES, PROGRAM, FIRST));
		assertFalse(ledger.unlock(owner, facility, SPECIES, PROGRAM, LAST));
		assertTrue(ledger.unlock(owner, facility, SPECIES, PROGRAM, FIRST));
		assertFalse(ledger.unlock(owner, facility, SPECIES, PROGRAM, FIRST));
		var tag = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
		assertEquals(25, restored.progress(owner, facility, SPECIES).orElseThrow().researchPoints());
		assertEquals(0, restored.progress(owner, facility, TYPE).orElseThrow().researchPoints());
		assertTrue(restored.unlock(owner, facility, SPECIES, PROGRAM, LAST));
		var recipe = new ResearchBlueprint(SPECIES, TYPE, 12, List.of(), Optional.empty(), true);
		assertFalse(restored.spend(owner, facility, RECIPE, recipe));
		assertTrue(restored.settle(owner, facility));
		assertFalse(restored.settle(owner, facility));
		assertFalse(restored.spend(stranger, facility, RECIPE, recipe));
		assertTrue(restored.spend(owner, facility, RECIPE, recipe));
		assertFalse(restored.spend(owner, facility, RECIPE, recipe));
		var result = restored.progress(owner, facility, SPECIES).orElseThrow();
		assertEquals(8, result.settledEnergy());
		assertEquals(0, result.pendingEnergy());
		assertEquals(0, result.researchPoints());
	}

	@Test
	void oneWorkerAndOneUnitCanOnlyProduceOneSettlement() {
		var job = session(owner, unit);
		assertFalse(queue.start(ledger, job));
		assertTrue(ledger.begin(owner, facility, 100));
		assertTrue(queue.start(ledger, job));
		assertSame(queue.sessions(), queue.sessions());
		assertTrue(queue.status(UUID.randomUUID(), facility, unit).isEmpty());
		assertFalse(queue.start(ledger, session(owner, UUID.randomUUID())));
		assertFalse(queue.start(ledger, session(UUID.randomUUID(), unit)));
		for (int tick = 0; tick < 140; tick++) assertFalse(queue.tick(ledger, job, SiteStatus.ACTIVE, 0, 0, random));
		assertEquals(5, job.positive());
		for (int tick = 0; tick < 50; tick++) assertFalse(queue.tick(ledger, job, SiteStatus.PAUSED, 0, 0, random));
		var status = queue.status(owner, facility, unit).orElseThrow();
		assertTrue(status.paused());
		assertEquals(5, status.positive());
		assertEquals(0, status.negative());
		for (int tick = 0; tick < 99; tick++) assertFalse(queue.tick(ledger, job, SiteStatus.ACTIVE, 100, 0, random));
		assertTrue(queue.tick(ledger, job, SiteStatus.ACTIVE, 100, 0, random));
		assertTrue(queue.empty());
		assertFalse(queue.start(ledger, job));
		assertTrue(queue.status(owner, facility, unit).isEmpty());
		assertTrue(queue.sessions().isEmpty());
		assertFalse(queue.tick(ledger, job, SiteStatus.ACTIVE, 100, 0, random));
		assertFalse(ledger.settle(owner, facility));
		assertEquals(20, ledger.progress(owner, facility, SPECIES).orElseThrow().pendingEnergy());
	}

	@Test
	void earlyExitSettlesPartialBoxesButInvalidationAndReplayNeverGrant() {
		ledger.begin(owner, facility, 10);
		var first = session(owner, unit);
		assertTrue(queue.start(ledger, first));
		for (int tick = 0; tick < 140; tick++) queue.tick(ledger, first, SiteStatus.ACTIVE, 0, 0, random);
		assertFalse(queue.tick(ledger, first, SiteStatus.LEFT, 0, 0, random));
		var second = session(owner, unit);
		assertTrue(queue.start(ledger, second));
		assertFalse(queue.tick(ledger, first, SiteStatus.ACTIVE, 0, 0, random));
		assertFalse(queue.cancel(UUID.randomUUID(), facility, unit));
		assertFalse(queue.tick(ledger, second, SiteStatus.INVALID, 0, 0, random));
		assertTrue(queue.empty());
		assertEquals(10, ledger.progress(owner, facility, SPECIES).orElseThrow().pendingEnergy());
	}

	@Test
	void overflowRejectsTheWholeAward() {
		ledger.begin(owner, facility, 1);
		var json = FacilityLedger.CODEC.encodeStart(JsonOps.INSTANCE, ledger).getOrThrow().getAsJsonObject();
		json.getAsJsonObject(facility.toString()).addProperty("settled_energy", Long.MAX_VALUE - 1);
		var full = FacilityLedger.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		assertFalse(full.award(owner, facility, SPECIES, PROGRAM, 1));
		assertEquals(0, full.progress(owner, facility, SPECIES).orElseThrow().researchPoints());
	}
}
