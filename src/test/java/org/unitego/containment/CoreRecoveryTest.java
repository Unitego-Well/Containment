package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.unitego.seedoflight.api.containment.FacilityRules;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoreRecoveryTest {
	private static final BlockPos POS = new BlockPos(12, 70, 8);
	private static final BlockPos DEATH = new BlockPos(-34, 57, 81);
	private static final Identifier SPECIES = Identifier.parse("minecraft:zombie");
	private static final WorkRisk RISK = new WorkRisk(1, true, Map.of(), 1);
	private final UUID owner = UUID.randomUUID();
	private final UUID specimen = UUID.randomUUID();
	private final UUID entity = UUID.randomUUID();
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel world = mock(ServerLevel.class);
	private final ServerLevel other = mock(ServerLevel.class);
	private final ServerPlayer player = mock(ServerPlayer.class);
	private final Mob subject = mock(Mob.class);
	private final CompoundTag data = new CompoundTag();
	private final FacilitySettings settings = new FacilitySettings();
	private FacilityLedger ledger = new FacilityLedger();
	private FacilityService service;
	private StationNode core;
	private RoomOccupancy room;
	private UUID facility;

	@BeforeEach void setup() {
		var storage = mock(SavedDataStorage.class);
		var players = mock(PlayerList.class);
		var managers = mock(ReloadableServerResources.class);
		var programs = new WorkPrograms();
		programs.apply(Map.of(SPECIES, new WorkProgram(1, Map.of(Identifier.parse("example:work"), 1D), List.of(), 1, 1, true, RISK)), null, null);
		doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
		doReturn(new ToolPrograms(id -> Optional.empty())).when(managers).getListener(ToolPrograms.KEY);
		doReturn(settings).when(managers).getListener(FacilitySettings.KEY);
		doAnswer(call -> ledger).when(storage).computeIfAbsent(any());
		doReturn(new WildClaims(Map.of())).when(storage).get(WildClaims.TYPE);
		doReturn(new MinecraftServer.ReloadableResources(null, managers)).when(server).getServerResources();
		when(server.isSameThread()).thenReturn(true);
		when(server.getPlayerList()).thenReturn(players);
		when(server.overworld()).thenReturn(world);
		when(server.getLevel(Level.OVERWORLD)).thenReturn(world);
		when(server.getLevel(Level.NETHER)).thenReturn(other);
		doReturn(List.of(world, other)).when(server).getAllLevels();
		when(world.getDataStorage()).thenReturn(storage);
		when(world.getServer()).thenReturn(server);
		when(world.dimension()).thenReturn(Level.OVERWORLD);
		when(other.getServer()).thenReturn(server);
		when(other.dimension()).thenReturn(Level.NETHER);
		when(players.getPlayer(owner)).thenReturn(player);
		when(player.level()).thenReturn(world);
		when(player.getUUID()).thenReturn(owner);
		when(player.isAlive()).thenReturn(true);
		when(player.position()).thenReturn(Vec3.atCenterOf(POS));
		service = FacilityService.find(server).orElseThrow();
		core = place(POS);
		facility = core.facility();
		data.store("containment:specimen", UUIDUtil.CODEC, specimen);
		when(subject.getPersistentData()).thenReturn(data);
		when(subject.getUUID()).thenReturn(entity);
		doReturn(EntityType.ZOMBIE).when(subject).getType();
		when(subject.isAlive()).thenReturn(true);
		when(world.getEntity(entity)).thenReturn(subject);
		assertTrue(core.assign(subject, service, 40));
		room = ledger.occupancy(facility, core.link().unit());
		assertEquals(41, room.revision());
	}

	private StationNode place(BlockPos position) {
		var node = new StationNode(position, FacilityBlocks.CORE.get().defaultBlockState());
		node.setLevel(world);
		node.initialize(player);
		node.ensureFacility(player, service);
		when(world.getBlockEntity(position)).thenReturn(node);
		return node;
	}

	private void restart() {
		var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		ledger = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
	}

	private void remove() { core.preRemoveSideEffects(POS, core.getBlockState()); }
	private void tick() { StandaloneFacilities.tick(new ServerTickEvent.Post(() -> true, server)); }
	private Intake intake() { return ledger.intake(owner, facility); }
	private RoomOccupancy current() { return ledger.occupancy(facility, room.core().unit()); }

	private void escape() {
		assertTrue(core.decreaseCounter(subject, RISK, mock(FacilityRoom.class)));
		assertEquals(42, current().revision());
		when(subject.level()).thenReturn(other);
		when(subject.blockPosition()).thenReturn(DEATH);
		when(subject.position()).thenReturn(Vec3.atCenterOf(DEATH));
		when(subject.getEncodeId()).thenReturn(SPECIES.toString());
		when(world.getEntity(entity)).thenReturn(null);
		when(world.getGameTime()).thenReturn(530L);
		when(other.getGameTime()).thenReturn(9000L);
		when(other.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
	}

	private final Map<ItemStack, List<?>> products = new IdentityHashMap<>();

	// 代码测试不绑定物品默认组件。只拦截新栈构造，核对实际发出的物品、数量和凭证写入。
	private MockedConstruction<ItemStack> captureProducts() {
		return mockConstruction(ItemStack.class, (stack, context) -> products.put(stack, context.arguments()));
	}

	private void leave(Entity.RemovalReason reason) {
		when(subject.getRemovalReason()).thenReturn(reason);
		try (var stacks = captureProducts()) {
			NeoForge.EVENT_BUS.post(new EntityLeaveLevelEvent(subject, other));
		}
	}

	private void kill() {
		var drops = new ArrayList<ItemEntity>();
		NeoForge.EVENT_BUS.post(new LivingDropsEvent(subject, mock(DamageSource.class), drops, false));
		assertTrue(drops.isEmpty());
		assertTrue(data.getBooleanOr("containment:breached", false));
		leave(Entity.RemovalReason.KILLED);
	}

	private void assertSingleShard() {
		var stack = ArgumentCaptor.forClass(ItemStack.class);
		verify(subject).spawnAtLocation(eq(other), stack.capture());
		assertEquals(List.of(FacilityBlocks.ECHO.get(), 1), products.get(stack.getValue()));
	}

	private void assertFreeSlot(boolean expected) {
		var spare = new StationNode.Link(GlobalPos.of(Level.OVERWORLD, POS.east()), UUID.randomUUID());
		var admission = new RoomOccupancy(spare, UUID.randomUUID(), UUID.randomUUID(), 1, false);
		FacilityServiceTest.withSetting("facility_capacity", 24, capacity -> {
			capacity.set(1);
			assertEquals(expected, ledger.canAdmit(owner, facility, admission, null));
		});
	}

	private boolean canceledOnJoin() {
		var event = new EntityJoinLevelEvent(subject, other, true);
		IncidentBook.join(event);
		return event.isCanceled();
	}

	@Nested
	class SharedSpecimens {
		private final LivingEntity proxy = mock(LivingEntity.class, withSettings().extraInterfaces(SpecimenIdentity.class));
		private final SpecimenIdentity binding = (SpecimenIdentity) proxy;
		private final Identifier otherSpecies = Identifier.parse("minecraft:cow");
		private final FacilityRoom enclosure = mock(FacilityRoom.class);

		@BeforeEach void replaceWithSharedType() {
			doReturn(EntityType.COW).when(proxy).getType();
			when(proxy.getUUID()).thenReturn(entity);
			when(proxy.isAlive()).thenReturn(true);
			when(proxy.level()).thenReturn(world);
			when(proxy.blockPosition()).thenReturn(POS.above());
			when(proxy.getPersistentData()).thenReturn(data);
			when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
			when(world.getEntity(entity)).thenReturn(proxy);
			when(enclosure.loaded(world)).thenReturn(true);
			when(enclosure.inside(POS.above())).thenReturn(true);
			when(enclosure.bounds()).thenReturn(new AABB(POS.above()));
			when(world.getEntitiesOfClass(eq(LivingEntity.class), any(), any())).thenAnswer(call -> {
				Predicate<LivingEntity> filter = call.getArgument(2);
				return filter.test(proxy) ? List.of(proxy) : List.of();
			});
		}

		@Test void workClaimsAndDemolitionRecheckTheLiveBindingBeforeCommitting() {
			var work = new StationWork(core);
			assertTrue(core.claim().present(world, enclosure));
			assertSame(proxy, work.specimen(world));
			when(binding.definitionId()).thenReturn(Optional.empty());
			assertFalse(core.claim().present(world, enclosure));
			assertNull(work.specimen(world));
			assertFalse(core.decreaseCounter(proxy, RISK, enclosure));
			assertFalse(core.release(player, service));
			when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
			remove();
			assertEquals(room, current());
			assertNull(intake().egg(specimen));
			verify(proxy, never()).discard();
			when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
			remove();
			verify(proxy).discard();
			assertEquals(SPECIES, intake().egg(specimen).species());
			assertTrue(current().vacant());
		}

		@Test void pendingDepartureSurvivesAnUnboundOrConflictingRejoin() {
			when(world.getEntity(entity)).thenReturn(null);
			remove();
			restart();
			when(binding.definitionId()).thenReturn(Optional.empty());
			assertFalse(ledger.retireOnJoin(facility, proxy));
			when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
			assertFalse(ledger.retireOnJoin(facility, proxy));
			when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
			assertTrue(ledger.retireOnJoin(facility, proxy));
			assertFalse(ledger.retireOnJoin(facility, proxy));
		}

		@Test void recallMatchesTheDefinitionAndBothIdentityMarkersAfterRestart() {
			assertTrue(core.decreaseCounter(proxy, RISK, enclosure));
			ledger.incidents(facility).recallAll(1200);
			restart();
			when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
			assertFalse(ledger.retireOnJoin(facility, proxy));
			when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
			data.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, UUID.randomUUID());
			assertFalse(ledger.retireOnJoin(facility, proxy));
			data.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, specimen);
			assertTrue(ledger.retireOnJoin(facility, proxy));
		}

		@Test void recoveryOnlyReattachesTheOriginalSharedEntityAndNeverRecreatesAMissingTransfer() {
			assertTrue(core.release(player, service));
			data.remove("containment:specimen");
			var pending = new LegacyFacilities.Recovery(specimen, SPECIES, Optional.of(entity), 0);
			try (var rooms = mockStatic(FacilityRoom.class)) {
				rooms.when(() -> FacilityRoom.scan(world, core)).thenReturn(enclosure);
				when(binding.definitionId()).thenReturn(Optional.empty());
				SpecimenIntake.recover(world, core, pending);
				SpecimenIntake.recover(world, core, new LegacyFacilities.Recovery(specimen, SPECIES, Optional.empty(), 0, true));
				assertNull(core.claim());
				when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
				data.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, UUID.randomUUID());
				SpecimenIntake.recover(world, core, pending);
				assertNull(core.claim());
				assertFalse(data.contains("containment:specimen"));
				data.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, specimen);
				SpecimenIntake.recover(world, core, pending);
				assertEquals(new StationNode.Claim(entity, SPECIES), core.claim());
				assertEquals(specimen, current().specimen());
				verify(world, never()).addFreshEntity(any());
			}
		}

		@Test void registrationKeepsTheWildReservationUntilItsDefinitionMatches() {
			assertTrue(core.release(player, service));
			var wild = WildClaims.get(server);
			data.remove("containment:specimen");
			data.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, specimen);
			when(binding.definitionId()).thenReturn(Optional.empty());
			assertFalse(WildClaims.reserve(player, facility, proxy));
			when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
			assertTrue(WildClaims.reserve(player, facility, proxy));
			var slot = wild.find(specimen, 0);
			assertEquals(SPECIES, slot.species());
			assertEquals(SPECIES, slot.region().orElseThrow().species());
			try (var rooms = mockStatic(FacilityRoom.class)) {
				rooms.when(() -> FacilityRoom.scan(world, core)).thenReturn(enclosure);
				when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
				assertFalse(WildClaims.releaseForCapture(world, proxy, facility));
				when(binding.definitionId()).thenReturn(Optional.empty());
				assertFalse(core.register(world, service));
				assertSame(slot, wild.find(specimen, 0));
				when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
				assertTrue(core.register(world, service));
				assertNull(wild.find(specimen, 0));
				assertEquals(new StationNode.Claim(entity, SPECIES), core.claim());
				assertEquals(specimen, current().specimen());
			}
		}

		@Test void deathRequiresTheOccupiedDefinitionBeforeIssuingAShell() {
			when(world.isLoaded(POS)).thenReturn(true);
			when(world.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
			when(world.addFreshEntity(any(EggShell.class))).thenReturn(true);
			when(proxy.getRemovalReason()).thenReturn(Entity.RemovalReason.KILLED);
			when(proxy.isAlive()).thenReturn(false);
			when(proxy.position()).thenReturn(Vec3.atCenterOf(POS.above()));
			var killed = new EntityLeaveLevelEvent(proxy, world);
			var wild = WildClaims.get(server);
			var shellId = UUID.randomUUID();
			try (var shells = mockConstruction(EggShell.class, (shell, context) -> when(shell.getUUID()).thenReturn(shellId))) {
				when(binding.definitionId()).thenReturn(Optional.empty());
				WildClaims.removed(killed);
				when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
				WildClaims.removed(killed);
				assertTrue(shells.constructed().isEmpty());
				assertEquals(room, current());
				when(binding.definitionId()).thenReturn(Optional.of(SPECIES));
				WildClaims.removed(killed);
				WildClaims.removed(killed);
				assertEquals(1, shells.constructed().size());
				assertEquals(new WildClaims.Claim(facility, SPECIES, shellId, 42, true, 0,
						Optional.empty(), Optional.of(room.core())), wild.find(specimen, 0));
				assertTrue(current().vacant());
			}
		}

		@Test void channelledToolStopsImmediatelyWhenItsSharedBindingDisappears() {
			var tools = ToolPrograms.current(server);
			var rule = new ToolProgram(ToolProgram.Mode.CHANNELLED, 30, 0, Optional.empty(), List.of(), true);
			tools.apply(Map.of(SPECIES, rule), null, null);
			assertTrue(ledger.begin(owner, facility, 10));
			when(world.isLoaded(POS)).thenReturn(true);
			when(player.blockPosition()).thenReturn(POS.above());
			try (var rooms = mockStatic(FacilityRoom.class)) {
				rooms.when(() -> FacilityRoom.scan(world, core)).thenReturn(enclosure);
				assertTrue(tools.use(player, core, false));
				assertTrue(tools.held(player, core));
				when(world.getGameTime()).thenReturn(1L);
				when(binding.definitionId()).thenReturn(Optional.empty());
				tools.tick(server);
				assertFalse(tools.held(player, core));
			}
		}

		@Test void aConflictingDefinitionCannotAuthorizeASealedTransfer() {
			var inventory = mock(Inventory.class);
			when(player.getInventory()).thenReturn(inventory);
			when(world.isLoaded(POS)).thenReturn(true);
			when(binding.definitionId()).thenReturn(Optional.of(otherSpecies));
			try (var rooms = mockStatic(FacilityRoom.class)) {
				rooms.when(() -> FacilityRoom.scan(world, core)).thenReturn(enclosure);
				assertFalse(SpecimenIntake.seal(player, core));
				assertEquals(room, current());
				assertNull(intake().egg(specimen));
				verify(proxy, never()).discard();
			}
		}
	}

	@Test void breakingTheCoreRetiresTheExactLiveEntityAndQueuesOneUnboundTicket() {
		assertTrue(ledger.begin(owner, facility, 10));
		assertTrue(ledger.schedule(facility, room.core().unit(), FacilityRules.DEFAULT.meltdownInterval()));
		when(world.getEntity(entity)).thenReturn(null);
		when(other.getEntity(entity)).thenReturn(subject);
		remove();
		remove();
		verify(subject).discard();
		assertNull(core.claim());
		assertEquals(0, ledger.deadline(facility, room.core().unit()));
		assertEquals(room.release(), current());
		assertEquals(new Intake.Egg(SPECIES, specimen, 42, false, Optional.empty(), Optional.empty()), intake().egg(specimen));
		assertNull(intake().egg(entity));
		assertFalse(ledger.restoreRoom(owner, facility, room));
		verify(world, never()).addFreshEntity(any());
	}

	@Test void manualReleaseDefersOnlyUnbindingAndSurvivesSubsequentDemolition() {
		when(world.getEntity(entity)).thenReturn(null);
		assertTrue(core.release(player, service));
		assertFalse(core.release(player, service));
		remove();
		restart();
		assertFalse(canceledOnJoin());
		assertFalse(data.contains("containment:issuer"));
		assertFalse(data.contains("containment:core"));
		assertEquals(specimen, data.read("containment:specimen", UUIDUtil.CODEC).orElseThrow());
		assertEquals(41, data.getLongOr("containment:version", -1));
		verify(subject, never()).discard();
		assertNull(intake().egg(specimen));
	}

	@Test void unloadedRetirementIgnoresWrongVersionsOwnersAndUnitsAfterRestart() {
		when(world.getEntity(entity)).thenReturn(null);
		remove();
		restart();
		data.putLong("containment:version", 42);
		assertFalse(canceledOnJoin());
		data.putLong("containment:version", 41);
		data.store("containment:issuer", UUIDUtil.CODEC, UUID.randomUUID());
		assertFalse(canceledOnJoin());
		data.store("containment:issuer", UUIDUtil.CODEC, facility);
		data.store("containment:core", StationNode.Link.CODEC, new StationNode.Link(room.core().position(), UUID.randomUUID()));
		assertFalse(canceledOnJoin());
		data.store("containment:core", StationNode.Link.CODEC, room.core());
		assertTrue(canceledOnJoin());
		assertTrue(ledger.isDirty());
	}

	@Test void legacyEntityRequiresBothTheRecordedUuidAndTheOriginalLiveMarker() {
		when(world.getEntity(entity)).thenReturn(null);
		remove();
		restart();
		var legacy = new CompoundTag();
		when(subject.getPersistentData()).thenReturn(legacy);
		legacy.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, UUID.randomUUID());
		assertFalse(canceledOnJoin());
		legacy.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, specimen);
		when(subject.getUUID()).thenReturn(UUID.randomUUID());
		assertFalse(canceledOnJoin());
		when(subject.getUUID()).thenReturn(entity);
		assertTrue(canceledOnJoin());
	}

	@Test void staleCoreOrConflictingEntityCannotRetireAnotherBinding() {
		var updated = new RoomOccupancy(room.core(), specimen, entity, 42, false);
		ledger.occupy(facility, updated);
		remove();
		assertEquals(updated, current());
		ledger.occupy(facility, room);
		data.store("containment:specimen", UUIDUtil.CODEC, UUID.randomUUID());
		assertFalse(core.release(player, service));
		remove();
		assertEquals(room, current());
		assertNull(intake().egg(specimen));
		verify(subject, never()).discard();
	}

	@Test void shellAndCoreRecoveryCannotBothSpendTheSameBinding() {
		var live = new WildClaims.Claim(facility, SPECIES, entity, 41, false, 0, Optional.empty(), Optional.of(room.core()));
		assertTrue(ledger.canShell(specimen, live));
		assertFalse(ledger.canShell(UUID.randomUUID(), live));
		var stale = new WildClaims.Claim(facility, SPECIES, entity, 40, false, 0, Optional.empty(), Optional.of(room.core()));
		assertFalse(ledger.canShell(specimen, stale));
		remove();
		restart();
		assertFalse(ledger.canShell(specimen, live));
		assertNull(ledger.retireShell(facility, specimen, live));
		assertFalse(ledger.canAdmit(owner, ledger.create(owner), new RoomOccupancy(
				new StationNode.Link(room.core().position(), UUID.randomUUID()), specimen, UUID.randomUUID(), 43, false), null));
	}

	@Test void aShellTicketStaysBoundUntilItsExactOriginalUnitIsRemoved() {
		var live = new WildClaims.Claim(facility, SPECIES, entity, 41, false, 0, Optional.empty(), Optional.of(room.core()));
		core.retire(ledger.retireShell(facility, specimen, live));
		var bound = new Intake.Egg(SPECIES, specimen, 43, false, Optional.of(room.core().position()), Optional.of(room.core().unit()));
		assertTrue(intake().admit(bound));
		var target = place(POS.east());
		var ordinary = intake().issue(SPECIES, -1);
		assertNull(ledger.issuer(owner, target.facility(), target.link(), bound));
		assertSame(intake(), ledger.issuer(owner, facility, room.core(), bound));
		remove();
		restart();
		assertSame(intake(), ledger.issuer(owner, target.facility(), target.link(), bound));
		assertNull(ledger.issuer(owner, target.facility(), target.link(), ordinary));
		assertEquals(bound, intake().egg(specimen));
		verify(subject, never()).discard();
	}

	@Test void missingUnitOrRevisionCannotReconstructAuthorityFromCoordinates() {
		for (var key : List.of("unit", "revision", "identity")) {
			var saved = core.saveWithoutMetadata(RegistryAccess.EMPTY);
			saved.remove(key);
			var stale = new StationNode(POS, core.getBlockState());
			stale.setLevel(world);
			stale.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, saved));
			stale.onLoad();
			stale.preRemoveSideEffects(POS, stale.getBlockState());
			assertEquals(room, current());
			assertNull(intake().egg(specimen));
		}
		verify(subject, never()).discard();
	}

	@Test void suppressionDefaultsToOneShellAndOneShardEvenAfterTheDropsEvent() {
		assertFalse(ContainmentConfig.autoRecontain());
		escape();
		var escaped = current();
		when(world.isLoaded(POS)).thenReturn(true);
		when(other.addFreshEntity(any(EggShell.class))).thenReturn(true);
		var shellId = UUID.randomUUID();
		try (var shells = mockConstruction(EggShell.class, (shell, context) -> when(shell.getUUID()).thenReturn(shellId))) {
			kill();
			leave(Entity.RemovalReason.KILLED);
			assertEquals(1, shells.constructed().size());
			var expected = new WildClaims.Claim(facility, SPECIES, shellId, 43, true, 0, Optional.empty(), Optional.empty());
			assertEquals(expected, WildClaims.get(server).find(specimen, 9000));
			verify(shells.constructed().getFirst()).bind(specimen, expected);
			verify(other).addFreshEntity(shells.constructed().getFirst());
		}
		assertSingleShard();
		assertEquals(escaped.release(), current());
		assertFreeSlot(true);
		assertNull(ledger.incidents(facility).escaped(entity));
		assertNull(ledger.incidents(facility).recall(entity, room.core().position()));
		assertNull(intake().egg(specimen));
		assertFalse(core.recovering());
	}

	@Test void automaticSuppressionReservesTheSlotAndRevivesOnceAtTheOriginalDeadlineAfterReload() {
		escape();
		var saved = core.saveWithoutMetadata(RegistryAccess.EMPTY);
		var escaped = current();
		FacilityServiceTest.withSetting("auto_recontain", false, setting -> {
			setting.set(true);
			assertTrue(ContainmentConfig.autoRecontain());
			kill();
			leave(Entity.RemovalReason.KILLED);
		});
		assertSingleShard();
		verify(other, never()).addFreshEntity(any());
		assertNull(WildClaims.get(server).find(specimen, 530));
		assertNull(intake().egg(specimen));
		assertFalse(ledger.releaseRoom(facility, escaped));
		restart();
		assertEquals(new RoomOccupancy(room.core(), specimen, specimen, 43, false), current());
		assertFreeSlot(false);
		assertFalse(ledger.containsEntity(entity));
		assertNull(ledger.incidents(facility).escaped(entity));
		assertEquals(730, ledger.incidents(facility).recall(entity, room.core().position()).cooldown());
		core.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, saved));
		core.onLoad();
		assertTrue(core.recovering());
		assertEquals(43, core.version());
		assertEquals(core.occupancy(), current());
		var pending = core.saveWithoutMetadata(RegistryAccess.EMPTY).read("recovery", LegacyFacilities.Recovery.CODEC).orElseThrow();
		assertEquals(new LegacyFacilities.Recovery(specimen, SPECIES, Optional.empty(), 730), pending);
		var interior = POS.above();
		var empty = mock(FacilityRoom.class);
		when(empty.bounds()).thenReturn(new AABB(interior));
		when(empty.inside(interior)).thenReturn(true);
		when(empty.loaded(world)).thenReturn(true);
		when(world.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
		when(world.noCollision(any(Zombie.class))).thenReturn(true);
		when(world.addFreshEntity(any(Zombie.class))).thenReturn(true);
		try (var rooms = mockStatic(FacilityRoom.class); var spawned = mockConstruction(Zombie.class, (zombie, context) -> {
			when(zombie.getUUID()).thenReturn(specimen);
			when(zombie.getPersistentData()).thenReturn(new CompoundTag());
			doReturn(EntityType.ZOMBIE).when(zombie).getType();
			when(zombie.isAlive()).thenReturn(true);
		})) {
			rooms.when(() -> FacilityRoom.scan(world, core)).thenReturn(empty);
			when(world.getGameTime()).thenReturn(729L);
			core.tickCore();
			assertTrue(spawned.constructed().isEmpty());
			when(world.getGameTime()).thenReturn(730L);
			core.tickCore();
			core.tickCore();
			assertEquals(1, spawned.constructed().size());
			var revived = spawned.constructed().getFirst();
			verify(revived).setUUID(specimen);
			verify(world).addFreshEntity(revived);
			assertEquals(44, revived.getPersistentData().getLongOr("containment:version", -1));
		}
		assertFalse(core.recovering());
		assertEquals(new StationNode.Claim(specimen, SPECIES), core.claim());
		assertEquals(new RoomOccupancy(room.core(), specimen, specimen, 44, false, Optional.of(SPECIES)), current());
	}

	@Test void aReplacedCoreReturnsOneUnboundEggAtTheDeathSiteAndRetriesOnlyTheEgg() {
		escape();
		var escaped = current();
		remove();
		var replacement = place(POS);
		restart();
		assertFreeSlot(false);
		when(other.isLoaded(DEATH)).thenReturn(true);
		when(other.addFreshEntity(any(ItemEntity.class))).thenReturn(false, true);
		var egg = new Intake.Egg(SPECIES, specimen, 43, false, Optional.empty(), Optional.empty());
		try (var drops = mockConstruction(ItemEntity.class, (drop, context) -> {
			assertSame(other, context.arguments().getFirst());
			assertEquals(List.of(-33.5, 57.5, 81.5), context.arguments().subList(1, 4));
			doReturn(context.arguments().get(4)).when(drop).getItem();
		})) {
			FacilityServiceTest.withSetting("auto_recontain", false, setting -> {
				setting.set(true);
				kill();
			});
			assertEquals(1, drops.constructed().size());
			assertEquals(escaped.release(), current());
			assertFreeSlot(true);
			assertEquals(egg, intake().egg(specimen));
			assertNull(ledger.issuer(owner, replacement.facility(), replacement.link(), egg));
			restart();
			leave(Entity.RemovalReason.KILLED);
			try (var stacks = captureProducts()) {
				tick();
				tick();
			}
			assertEquals(2, drops.constructed().size());
			var expected = new LegacyDeliveries.Pending(facility, owner, SPECIES, GlobalPos.of(Level.NETHER, DEATH), 43, false);
			for (var drop : drops.constructed()) {
				verify(drop).setUUID(expected.identity(specimen));
				assertEquals(List.of(FacilityBlocks.EGG.get()), products.get(drop.getItem()));
				verify(drop.getItem()).set(FacilityBlocks.TOKEN.get(), egg);
			}
		}
		assertSingleShard();
		verify(world, never()).addFreshEntity(any());
		verify(other, never()).addFreshEntity(any(EggShell.class));
		assertNull(WildClaims.get(server).find(specimen, 530));
		assertNull(ledger.incidents(facility).escaped(entity));
		assertSame(intake(), ledger.issuer(owner, replacement.facility(), replacement.link(), egg));
		assertNull(ledger.occupancy(replacement.facility(), replacement.link().unit()));
	}

	@Test void onlyTheCurrentKilledBreachCanAdvanceALoadedRoomAndCancelItsDeadline() {
		assertTrue(ledger.begin(owner, facility, 10));
		assertTrue(ledger.schedule(facility, room.core().unit(), FacilityRules.DEFAULT.meltdownInterval()));
		escape();
		var escaped = current();
		when(world.isLoaded(POS)).thenReturn(true);
		when(subject.getEncodeId()).thenReturn(null);
		FacilityServiceTest.withSetting("auto_recontain", false, setting -> {
			setting.set(true);
			leave(Entity.RemovalReason.DISCARDED);
			data.putLong("containment:version", 41);
			kill();
			data.putLong("containment:version", 42);
			data.store("containment:specimen", UUIDUtil.CODEC, UUID.randomUUID());
			kill();
			data.store("containment:specimen", UUIDUtil.CODEC, specimen);
			assertEquals(escaped, current());
			assertNotNull(ledger.incidents(facility).escaped(entity));
			assertTrue(ledger.deadline(facility, room.core().unit()) > 0);
			verify(subject, never()).spawnAtLocation(eq(other), any(ItemStack.class));
			var replay = data.copy();
			kill();
			assertTrue(core.recovering());
			assertEquals(43, core.version());
			assertEquals(0, ledger.deadline(facility, room.core().unit()));
			restart();
			when(subject.getPersistentData()).thenReturn(replay);
			leave(Entity.RemovalReason.KILLED);
		});
		assertSingleShard();
		verify(other, never()).addFreshEntity(any());
		assertTrue(ledger.active(owner, facility));
		assertEquals(new RoomOccupancy(room.core(), specimen, specimen, 43, false, Optional.of(SPECIES)), current());
		when(world.isLoaded(POS)).thenReturn(false);
		remove();
		assertEquals(44, intake().egg(specimen).version());
		assertTrue(current().vacant());
	}

	@Test void aCustomSuppressionTableKeepsItsDamageContextAndReplacesTheShard() {
		escape();
		var table = ResourceKey.create(Registries.LOOT_TABLE, Identifier.parse("example:suppression"));
		settings.apply(Map.of(Identifier.parse("lobecorp:default"), FacilityRules.DEFAULT.withLootTable(table)), null, null);
		var source = mock(DamageSource.class);
		FacilityServiceTest.withSetting("auto_recontain", false, setting -> {
			setting.set(true);
			data.putLong("containment:version", 41);
			NeoForge.EVENT_BUS.post(new LivingDropsEvent(subject, source, new ArrayList<>(), true));
			verify(subject, never()).dropFromLootTable(eq(other), eq(source), eq(true), eq(table), any());
			data.putLong("containment:version", 42);
			for (int index = 0; index < 2; index++) {
				NeoForge.EVENT_BUS.post(new LivingDropsEvent(subject, source, new ArrayList<>(), true));
			}
			leave(Entity.RemovalReason.KILLED);
		});
		verify(subject).dropFromLootTable(eq(other), eq(source), eq(true), eq(table), any());
		verify(subject, never()).spawnAtLocation(eq(other), any(ItemStack.class));
		assertEquals(43, current().revision());
		assertNull(ledger.incidents(facility).escaped(entity));
	}

	@Test void legacyLiveMarkerRequiresTheRecordedBreachAndRejectsMixedIdentity() {
		escape();
		var original = current();
		var legacy = new CompoundTag();
		when(subject.getPersistentData()).thenReturn(legacy);
		when(subject.getEncodeId()).thenReturn(null);
		FacilityServiceTest.withSetting("auto_recontain", false, setting -> {
			setting.set(true);
			legacy.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, UUID.randomUUID());
			leave(Entity.RemovalReason.KILLED);
			legacy.store(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC, specimen);
			legacy.putLong("containment:version", 42);
			leave(Entity.RemovalReason.KILLED);
			assertEquals(original, current());
			legacy.remove("containment:version");
			leave(Entity.RemovalReason.KILLED);
		});
		assertSingleShard();
		assertEquals(new RoomOccupancy(room.core(), specimen, specimen, 43, false), current());
		assertEquals(730, ledger.incidents(facility).recall(entity, room.core().position()).cooldown());
	}

	@Test void escapeKeepsItsSlotUntilEmergencyRecallEvenAfterReplacementAndRestart() {
		assertTrue(ledger.begin(owner, facility, 10));
		assertTrue(core.decreaseCounter(subject, RISK, mock(FacilityRoom.class)));
		var escaped = current();
		remove();
		var replacement = place(POS);
		restart();
		assertEquals(escaped, current());
		assertNull(intake().egg(specimen));
		verify(subject, never()).discard();
		assertTrue(service.terminateShift(player, facility, 0));
		assertFalse(service.terminateShift(player, facility, 0));
		verify(subject).discard();
		assertEquals(escaped.release(), current());
		assertEquals(43, intake().egg(specimen).version());
		assertNull(ledger.occupancy(replacement.facility(), replacement.link().unit()));
		data.putLong("containment:version", 43);
		assertFalse(canceledOnJoin());
	}

	@Test void recallFollowedByRemovalBeforeTheNextCoreTickStillReturnsTheSpecimen() {
		assertTrue(ledger.begin(owner, facility, 10));
		assertTrue(core.decreaseCounter(subject, RISK, mock(FacilityRoom.class)));
		assertTrue(service.terminateShift(player, facility, 0));
		remove();
		assertTrue(current().vacant());
		assertEquals(43, intake().egg(specimen).version());
		verify(subject).discard();
	}

	private void loadRecovery(boolean relocating) {
		assertTrue(core.release(player, service));
		var saved = core.saveWithoutMetadata(RegistryAccess.EMPTY);
		saved.store("identity", UUIDUtil.CODEC, specimen);
		saved.store("recovery", LegacyFacilities.Recovery.CODEC, new LegacyFacilities.Recovery(specimen, SPECIES,
				relocating ? Optional.of(entity) : Optional.empty(), 900, relocating));
		core.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, saved));
		core.onLoad();
		assertTrue(core.recovering());
	}

	@Test void revivingWithoutAnEntityReturnsOneEggAndNeverRetiresThePlaceholderUuid() {
		loadRecovery(false);
		assertEquals(specimen, current().entity());
		remove();
		restart();
		assertEquals(43, intake().egg(specimen).version());
		assertTrue(current().vacant());
		verify(world, never()).getEntity(specimen);
		verify(subject, never()).discard();
	}

	@Test void relocatingIsNotASecondSourceOfDormantEggs() {
		loadRecovery(true);
		remove();
		assertNull(intake().egg(specimen));
		verify(subject, never()).discard();
	}

	@Test void unloadedCoreKeepsItsRecoveryTicketPendingAcrossRestart() {
		remove();
		restart();
		tick();
		verify(world, never()).addFreshEntity(any());
		var replacement = place(POS);
		var egg = intake().egg(specimen);
		assertNotNull(egg);
		assertNull(ledger.issuer(owner, replacement.facility(), replacement.link(), egg));
		restart();
		assertEquals(egg, intake().egg(specimen));
		assertNull(ledger.issuer(owner, replacement.facility(), replacement.link(), egg));
	}

	@Test void sealedDeadlineSurvivesRejectedPlacementAndRestart() {
		var snapshot = new CompoundTag();
		snapshot.putString("id", SPECIES.toString());
		var egg = intake().seal(SPECIES, specimen, 41, snapshot, 117);
		assertNotNull(egg);
		assertTrue(intake().consume(egg));
		intake().restore(egg);
		restart();
		assertEquals(117, intake().migrationDeadline(specimen, 0));
		assertEquals(snapshot, intake().snapshot(egg));
		assertTrue(intake().consume(egg));
		intake().finish(egg);
		assertEquals(-1, intake().migrationDeadline(specimen, -1));
		assertNull(intake().snapshot(egg));
	}

	@Test void legacyMigrationDeadlinesRemainAbsoluteForSealedAndContainedSpecimens() {
		var source = new CompoundTag();
		var records = new CompoundTag();
		var record = new CompoundTag();
		record.putString("state", "DORMANT_EGG");
		record.putLong("claim_version", 70);
		record.putLong("migration_expire_game_time", 1500);
		record.store("definition", Identifier.CODEC, SPECIES);
		records.put(specimen.toString(), record);
		var contained = UUID.randomUUID();
		var active = record.copy();
		active.putString("state", "CONTAINED");
		active.putLong("migration_expire_game_time", 2200);
		active.store("entity", UUIDUtil.CODEC, entity);
		records.put(contained.toString(), active);
		source.put("specimens", records);
		var saved = Intake.CODEC.encodeStart(NbtOps.INSTANCE, Intake.readLegacy(source)).getOrThrow();
		var restored = Intake.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(restored.egg(specimen).relocated());
		assertNull(restored.egg(contained));
		assertEquals(1500, restored.migrationDeadline(specimen, 0));
		assertEquals(2200, restored.migrationDeadline(contained, 0));
	}

	@Test void legacyRecoveryIsNotRelocationEvenWhenAnOldMigrationCooldownRemains() {
		var source = new CompoundTag();
		var records = new CompoundTag();
		var record = new CompoundTag();
		record.putString("state", "DORMANT_EGG");
		record.putLong("claim_version", 70);
		record.putLong("migration_expire_game_time", 1500);
		record.store("definition", Identifier.CODEC, SPECIES);
		record.putBoolean("pending_recovery_drop", true);
		records.put(specimen.toString(), record);
		source.put("specimens", records);
		assertNull(Intake.readLegacy(source).egg(specimen));
		record.store("last_position", GlobalPos.CODEC, room.core().position());
		var previous = Intake.readLegacy(source);
		var egg = previous.egg(specimen);
		assertFalse(egg.relocated());
		assertEquals(0, previous.migrationDeadline(specimen, 0));
		assertTrue(previous.recovery(egg));
		record.store("entity", UUIDUtil.CODEC, entity);
		assertNull(Intake.readLegacy(source).egg(specimen));
	}
}
