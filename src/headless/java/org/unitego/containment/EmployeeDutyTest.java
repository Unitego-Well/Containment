package org.unitego.containment;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.lobecorp.integration.HeadlessTestServer;
import org.unitego.seedoflight.api.combat.EquipmentComponents;
import org.unitego.seedoflight.api.containment.EmployeeEquipmentEvent;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.virtue.VirtueRequirements;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

@Tag("headless-game")
@Timeout(180)
class EmployeeDutyTest {
	private static final BlockPos CORE = new BlockPos(6, 65, 6);
	private static final BlockPos CONSOLE = CORE.north(2);
	private static final BlockPos GATE = CORE.east();
	private static final BlockPos TERMINAL = GATE.east();
	private static final Identifier COW = Identifier.withDefaultNamespace("cow");
	private static final Identifier SUIT = Identifier.parse("lobecorp:penitence_suit");
	private static final InteractionHand HAND = InteractionHand.OFF_HAND;

	@Test
	void hiredEmployeeRetainsSupervisorAndEquipmentAcrossRestart(@TempDir Path directory) throws Exception {
		var profile = new GameProfile(UUID.randomUUID(), "Supervisor");
		var equipped = ModList.get().isLoaded("ego_equipment");
		UUID facility;
		UUID member;
		RoomOccupancy previous;
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(CORE);
			var owner = supervisor(server, profile);
			var other = server.createPlayer("Other");
			other.setPos(owner.position());
			var service = FacilityService.find(server).orElseThrow();
			var core = buildRoom(owner);
			core.ensureFacility(owner, service);
			facility = core.facility();
			var employee = recruit(owner, other, facility, service.create(owner));
			member = employee.getUUID();
			checkSavedIdentity(owner, other, employee);
			checkInteraction(server, employee, owner, other, equipped);
		}
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(CORE);
			var owner = supervisor(server, profile);
			var other = server.createPlayer("Other");
			other.setPos(owner.position());
			var employee = assertInstanceOf(Employee.class, server.overworld().getEntity(member));
			assertTrue(employee.isPersistenceRequired());
			assertTrue(employee.serves(profile.id(), facility));
			assertFalse(employee.serves(other.getUUID(), facility));
			assertFalse(employee.serves(profile.id(), UUID.randomUUID()));
			assertTrue(ConductorPanel.permitted(owner, employee));
			assertFalse(ConductorPanel.permitted(other, employee));
			if (equipped) {
				recoverSuit(server, employee, owner, other);
			}
			// GroundPathNavigation needs a physics tick after reload, including without equipment.
			server.tick(2);
			assertTrue(employee.onGround());
			var core = assertInstanceOf(StationNode.class, owner.level().getBlockEntity(CORE));
			assertEquals(facility, core.facility());
			checkDispatch(server, core, employee, owner, other);
			previous = checkCoreRemoval(server, core);
		}
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(CORE);
			checkRecovery(server, supervisor(server, profile), facility, previous);
		}
	}

	private static ServerPlayer supervisor(HeadlessTestServer server, GameProfile profile) {
		var player = server.createPlayer(profile);
		player.setGameMode(GameType.SURVIVAL);
		player.setPos(Vec3.atBottomCenterOf(GATE.north()));
		return player;
	}

	private static StationNode station(ServerPlayer owner, BlockPos position, StationBlock block) {
		var level = owner.level();
		level.setBlockAndUpdate(position, block.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH));
		var node = assertInstanceOf(StationNode.class, level.getBlockEntity(position));
		node.initialize(owner);
		return node;
	}

	private static StationNode buildRoom(ServerPlayer owner) {
		var level = owner.level();
		for (var pos : BlockPos.betweenClosed(CORE.offset(-1, -1, -3), CORE.offset(5, -1, 6))) {
			level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
		}
		var inside = new AABB(CORE.south()).minmax(new AABB(CORE.offset(4, 3, 5)));
		for (var pos : BlockPos.betweenClosed(CORE.west(), CORE.offset(5, 4, 6))) {
			if (!inside.contains(pos.getCenter())) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
		}
		var core = station(owner, CORE, FacilityBlocks.CORE.get());
		var console = station(owner, CONSOLE, FacilityBlocks.CONSOLE.get());
		var terminal = station(owner, TERMINAL, FacilityBlocks.TERMINAL.get());
		for (var node : List.of(console, terminal)) {
			var linker = new ItemStack(FacilityBlocks.LINKER.get());
			core.link(owner, linker);
			node.link(owner, linker);
			assertSame(core, node.core(owner));
		}
		var door = FacilityBlocks.DOOR.get().defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
		level.setBlock(GATE, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), Block.UPDATE_CLIENTS);
		level.setBlock(GATE.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_CLIENTS);
		assertNotNull(FacilityRoom.scan(level, core));
		return core;
	}

	private static Employee recruit(ServerPlayer owner, ServerPlayer other, UUID facility, UUID elsewhere) {
		int fee = FacilitySettings.get(owner.level().getServer()).hireEmeralds();
		other.getInventory().setItem(0, new ItemStack(Items.EMERALD, fee));
		assertFalse(Employees.hire(other, CONSOLE, facility));
		assertEquals(fee, other.getInventory().countItem(Items.EMERALD));
		var inventory = owner.getInventory();
		inventory.setItem(0, new ItemStack(Items.EMERALD, fee - 1));
		assertFalse(Employees.hire(owner, CONSOLE, facility));
		inventory.setItem(1, new ItemStack(Items.EMERALD, 2));
		assertFalse(Employees.hire(owner, CONSOLE, elsewhere));
		assertFalse(Employees.hire(owner, TERMINAL, facility));
		assertEquals(fee + 1, inventory.countItem(Items.EMERALD));
		assertTrue(Employees.hire(owner, CONSOLE, facility));
		assertEquals(1, inventory.countItem(Items.EMERALD));
		var staff = Employees.available(owner, TERMINAL, facility);
		assertEquals(1, staff.size());
		assertTrue(Employees.available(owner, TERMINAL, elsewhere).isEmpty());
		assertTrue(Employees.available(other, TERMINAL, facility).isEmpty());
		return staff.getFirst();
	}

	private static void checkSavedIdentity(ServerPlayer owner, ServerPlayer other, Employee employee) {
		var level = owner.level();
		var report = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(report, level.registryAccess());
		employee.saveWithoutId(output);
		var tag = output.buildResult();
		assertEquals(owner.getUUID(), tag.read("supervisor", UUIDUtil.CODEC).orElseThrow());
		var restored = Employees.TYPE.get().create(level, EntitySpawnReason.LOAD);
		assertNotNull(restored);
		tag.store("supervisor", UUIDUtil.CODEC, other.getUUID());
		restored.load(TagValueInput.create(report, level.registryAccess(), tag));
		assertFalse(restored.supervisedBy(other.getUUID()));
		tag.store("supervisor", UUIDUtil.CODEC, owner.getUUID());
		tag.putBoolean("PersistenceRequired", false);
		tag.store("gate", BlockPos.CODEC, GATE);
		restored.load(TagValueInput.create(report, level.registryAccess(), tag));
		assertTrue(restored.isPersistenceRequired());
		assertTrue(restored.onDuty());
		owner.setShiftKeyDown(true);
		assertEquals(InteractionResult.PASS, restored.interact(owner, HAND, Vec3.ZERO));
		owner.setShiftKeyDown(false);
		tag.remove("facility");
		restored.load(TagValueInput.create(report, level.registryAccess(), tag));
		assertFalse(restored.supervisedBy(owner.getUUID()));
		assertFalse(restored.onDuty());
		assertTrue(report.isEmpty());
	}

	private static void checkInteraction(HeadlessTestServer server, Employee employee, ServerPlayer owner,
	                                     ServerPlayer other, boolean equipped) {
		var events = new ArrayList<EmployeeEquipmentEvent>();
		Consumer<EmployeeEquipmentEvent> observe = event -> events.add(event);
		NeoForge.EVENT_BUS.addListener(observe);
		try {
			other.setShiftKeyDown(true);
			assertEquals(InteractionResult.PASS, employee.interact(other, HAND, Vec3.ZERO));
			assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
			owner.setGameMode(GameType.SPECTATOR);
			owner.setShiftKeyDown(true);
			assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
			assertTrue(events.isEmpty());
			owner.setGameMode(GameType.SURVIVAL);
			owner.setShiftKeyDown(true);
			var ordinary = new ItemStack(Items.IRON_CHESTPLATE);
			owner.setItemInHand(HAND, ordinary);
			assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
			assertEquals(1, events.size());
			var event = events.getFirst();
			assertSame(employee, event.employee());
			assertSame(owner, event.supervisor());
			assertSame(HAND, event.hand());
			assertFalse(event.handled());
			assertSame(ordinary, owner.getItemInHand(HAND));
			owner.setItemInHand(HAND, ItemStack.EMPTY);
			assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
		} finally {
			NeoForge.EVENT_BUS.unregister(observe);
		}
		if (!equipped) return;
		var suit = new ItemStack(BuiltInRegistries.ITEM.getOptional(SUIT).orElseThrow());
		suit.set(DataComponents.CUSTOM_NAME, Component.literal("Duty"));
		var requirement = VirtueRequirements.fromLegacy(500, 0, 0, 0, 0);
		var data = VirtueRequirements.CODEC.encodeStart(NbtOps.INSTANCE, requirement).getOrThrow();
		suit.set(EquipmentComponents.REQUIREMENTS.get(), CustomData.of(data.asCompound().orElseThrow()));
		owner.setItemInHand(HAND, suit);
		assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
		assertEquals(1, suit.getCount());
		suit.remove(EquipmentComponents.REQUIREMENTS.get());
		assertEquals(InteractionResult.SUCCESS, employee.interact(owner, HAND, Vec3.ZERO));
		assertTrue(owner.getItemInHand(HAND).isEmpty());
		var replacement = new ItemStack(BuiltInRegistries.ITEM.getOptional(SUIT).orElseThrow());
		owner.setItemInHand(HAND, replacement);
		assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
		assertEquals(1, replacement.getCount());
		server.tick(2);
		assertEquals(6D, employee.getAttributeValue(Attributes.ARMOR));
	}

	private static void recoverSuit(HeadlessTestServer server, Employee employee, ServerPlayer owner, ServerPlayer other) {
		server.tick(2);
		assertEquals(6D, employee.getAttributeValue(Attributes.ARMOR));
		other.setShiftKeyDown(true);
		assertEquals(InteractionResult.PASS, employee.interact(other, HAND, Vec3.ZERO));
		assertTrue(other.getItemInHand(HAND).isEmpty());
		owner.setShiftKeyDown(true);
		assertEquals(InteractionResult.SUCCESS, employee.interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO));
		var suit = owner.getMainHandItem();
		assertEquals(SUIT, BuiltInRegistries.ITEM.getKey(suit.getItem()));
		assertEquals(Component.literal("Duty"), suit.get(DataComponents.CUSTOM_NAME));
		assertEquals(1, suit.getCount());
		assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
		server.tick(2);
		assertEquals(0D, employee.getAttributeValue(Attributes.ARMOR));
		owner.setGameMode(GameType.CREATIVE);
		owner.setShiftKeyDown(true);
		assertEquals(InteractionResult.SUCCESS, employee.interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO));
		assertEquals(1, owner.getMainHandItem().getCount());
		owner.setGameMode(GameType.SURVIVAL);
	}

	private static void checkDispatch(HeadlessTestServer server, StationNode core, Employee employee,
	                                  ServerPlayer owner, ServerPlayer other) {
		var service = FacilityService.find(server).orElseThrow();
		var level = server.overworld();
		var program = new WorkProgram(1, Map.of(WorkOpportunity.INSTINCT, 1D), List.of(), 1, 1, true);
		WorkPrograms.current(server).apply(Map.of(COW, program), server.getResourceManager(), null);
		var cow = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
		assertNotNull(cow);
		cow.setNoAi(true);
		cow.setPos(Vec3.atBottomCenterOf(GATE.south(3)));
		assertTrue(level.addFreshEntity(cow));
		assertTrue(core.register(level, service));
		var facility = core.facility();
		var unit = core.link().unit();
		var type = WorkOpportunity.INSTINCT;
		var job = new Assignment(facility, unit, core.version(), COW, type);
		var id = employee.getUUID();
		assertTrue(service.beginShift(owner, facility, 10));
		var elsewhere = service.create(owner);
		assertTrue(service.beginShift(owner, elsewhere, 10));
		var otherFacility = service.create(other);
		assertTrue(service.beginShift(other, otherFacility, 10));
		FacilityService.Site site = (staff, room, version) -> FacilityService.SiteStatus.ACTIVE;
		assertFalse(service.start(other, employee, new Assignment(otherFacility, unit, core.version(), COW, type), site));
		assertFalse(service.start(owner, employee, new Assignment(elsewhere, unit, core.version(), COW, type), site));
		assertTrue(service.start(owner, employee, job, site));
		assertFalse(ConductorPanel.permitted(owner, employee));
		assertTrue(service.cancel(owner, facility, unit));
		assertTrue(ConductorPanel.permitted(owner, employee));
		assertFalse(Employees.assign(other, TERMINAL, id, service, core, job));
		assertFalse(Employees.assign(owner, CONSOLE, id, service, core, job));
		assertFalse(Employees.assign(owner, TERMINAL, cow.getUUID(), service, core, job));
		for (var stale : List.of(new Assignment(elsewhere, unit, core.version(), COW, type),
				new Assignment(facility, UUID.randomUUID(), core.version(), COW, type),
				new Assignment(facility, unit, core.version() + 1, COW, type),
				new Assignment(facility, unit, core.version(), Identifier.withDefaultNamespace("pig"), type))) {
			assertFalse(Employees.assign(owner, TERMINAL, id, service, core, stale));
		}
		employee.setNoAi(true);
		assertFalse(Employees.assign(owner, TERMINAL, id, service, core, job));
		employee.setNoAi(false);
		var orders = ConductorData.get(server);
		var team = "supervisor/" + owner.getUUID();
		orders.putTeam(team);
		assertTrue(orders.join(employee, team));
		assertFalse(service.start(owner, employee, job, site));
		assertFalse(Employees.assign(owner, TERMINAL, id, service, core, job));
		orders.remove(id);
		assertFalse(employee.onDuty());
		assertTrue(WorkPrograms.current(server).queue.empty());
		checkRoster(level, core, owner, employee, job, service);
		assertFalse(Employees.assign(owner, TERMINAL, id, service, core, job));
		var linker = new ItemStack(FacilityBlocks.LINKER.get());
		core.link(owner, linker);
		assertTrue(assertInstanceOf(DoorAccess.class, level.getBlockEntity(GATE)).select(owner, linker));
		owner.setPos(Vec3.atBottomCenterOf(TERMINAL.north()));
		other.setPos(Vec3.atBottomCenterOf(TERMINAL.east().north()));
		assertTrue(Employees.assign(owner, TERMINAL, id, service, core, job));
		assertTrue(employee.onDuty());
		assertFalse(ConductorPanel.permitted(owner, employee));
		assertTrue(Employees.available(owner, TERMINAL, facility).isEmpty());
		assertFalse(Employees.assign(owner, TERMINAL, id, service, core, job));
		assertEquals(id, service.status(owner, facility, unit).orElseThrow().worker());
		assertTrue(service.status(other, facility, unit).isEmpty());
		assertFalse(service.cancel(other, facility, unit));
		var route = employee.route();
		assertNotEquals(GATE.south(), route.work());
		for (int tick = 0; tick < 600 && service.status(owner, facility, unit).orElseThrow().paused(); tick++) {
			server.tick(1);
		}
		assertTrue(route.ready(level, employee));
		assertEquals(route.work(), employee.blockPosition());
		checkReward(server, owner, other, employee);
		assertTrue(service.status(owner, facility, unit).isEmpty());
		for (int tick = 0; tick < 100 && employee.onDuty(); tick++) server.tick(1);
		assertFalse(employee.onDuty());
		assertTrue(employee.blockPosition().getZ() < GATE.getZ());
		assertEquals(1, service.progress(owner, facility, COW).orElseThrow().pendingEnergy());
		assertEquals(0, service.progress(owner, elsewhere, COW).orElseThrow().pendingEnergy());
		if (ModList.get().isLoaded("ego_equipment")) assertEquals(6D, employee.getAttributeValue(Attributes.ARMOR));
		employee.kill(level);
		assertFalse(employee.isAlive());
		assertEquals(InteractionResult.PASS, employee.interact(owner, HAND, Vec3.ZERO));
		assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(CORE).inflate(8),
				drop -> SUIT.equals(BuiltInRegistries.ITEM.getKey(drop.getItem().getItem()))).isEmpty());
	}

	private static RoomOccupancy checkCoreRemoval(HeadlessTestServer server, StationNode core) {
		var level = server.overworld();
		var ledger = FacilityLedger.get(server);
		var facility = core.facility();
		var unit = core.link().unit();
		var previous = ledger.occupancy(facility, unit);
		assertNotNull(previous);
		assertNotNull(level.getEntity(previous.entity()));
		var rejected = new ArrayList<UUID>();
		Consumer<EntityJoinLevelEvent> reject = event -> {
			if (event.getEntity() instanceof ItemEntity drop && drop.getItem().is(FacilityBlocks.EGG.get())) {
				rejected.add(drop.getUUID());
				event.setCanceled(true);
			}
		};
		NeoForge.EVENT_BUS.addListener(reject);
		try {
			assertTrue(level.removeBlock(CORE, false));
		} finally {
			NeoForge.EVENT_BUS.unregister(reject);
		}
		assertEquals(1, rejected.size());
		assertNull(level.getEntity(rejected.getFirst()));
		assertNull(level.getEntity(previous.entity()));
		assertTrue(ledger.occupancy(facility, unit).vacant());
		return previous;
	}

	private static void checkRecovery(HeadlessTestServer server, ServerPlayer owner, UUID facility, RoomOccupancy previous) {
		var level = server.overworld();
		var ledger = FacilityLedger.get(server);
		var program = new WorkProgram(1, Map.of(WorkOpportunity.INSTINCT, 1D), List.of(), 1, 1, true);
		WorkPrograms.current(server).apply(Map.of(COW, program), server.getResourceManager(), null);
		server.tick(41);
		var eggs = level.getEntitiesOfClass(ItemEntity.class, new AABB(CORE).inflate(2),
				drop -> drop.getItem().is(FacilityBlocks.EGG.get()));
		assertEquals(1, eggs.size());
		var stack = eggs.getFirst().getItem().copy();
		eggs.getFirst().discard();
		var token = stack.get(FacilityBlocks.TOKEN.get());
		assertNotNull(token);
		assertEquals(previous.specimen(), token.specimen());
		assertEquals(previous.revision() + 1, token.version());
		var replacement = station(owner, CORE, FacilityBlocks.CORE.get());
		replacement.ensureFacility(owner, FacilityService.find(server).orElseThrow());
		assertNotEquals(previous.core().unit(), replacement.link().unit());
		var expected = new LegacyDeliveries.Pending(facility, owner.getUUID(), COW, previous.core().position(), token.version(), false);
		assertEquals(expected.identity(token.specimen()), eggs.getFirst().getUUID());
		var stranger = UUID.randomUUID();
		assertNull(ledger.issuer(stranger, ledger.create(stranger), replacement.link(), token));
		var wrongVersion = new Intake.Egg(COW, token.specimen(), token.version() - 1, false, Optional.empty(), Optional.empty());
		assertNull(ledger.issuer(owner.getUUID(), replacement.facility(), replacement.link(), wrongVersion));
		var copy = stack.copy();
		assertTrue(replacement.accessible(owner), "Supervisor must be at the new core");
		assertSame(ledger.intake(owner.getUUID(), facility), ledger.issuer(owner.getUUID(), replacement.facility(), replacement.link(), token));
		var room = FacilityRoom.scan(level, replacement);
		assertNotNull(room, "The rebuilt room must have a valid airlock");
		var door = FacilityBlocks.DOOR.get();
		door.setOpen(owner, level, level.getBlockState(GATE), GATE, true);
		assertFalse(SpecimenIntake.place(owner, replacement, stack));
		assertEquals(token, ledger.intake(owner.getUUID(), facility).egg(token.specimen()));
		assertEquals(1, stack.getCount());
		door.setOpen(owner, level, level.getBlockState(GATE), GATE, false);
		assertTrue(SpecimenIntake.candidates(server).contains(token.species()), token.species().toString());
		assertTrue(level.getEntitiesOfClass(Mob.class, room.bounds(), mob -> mob.getType() == EntityType.COW).isEmpty());
		assertTrue(SpecimenIntake.place(owner, replacement, stack));
		assertTrue(stack.isEmpty());
		assertNull(ledger.intake(owner.getUUID(), facility).egg(token.specimen()));
		var occupied = ledger.occupancy(replacement.facility(), replacement.link().unit());
		assertEquals(previous.specimen(), occupied.specimen());
		assertEquals(token.version() + 1, occupied.revision());
		assertNull(ledger.issuer(owner.getUUID(), replacement.facility(), replacement.link(), copy.get(FacilityBlocks.TOKEN.get())));
	}

	private static void checkRoster(ServerLevel level, StationNode core, ServerPlayer owner, Employee employee,
	                                Assignment job, FacilityService service) {
		var nearer = new ArrayList<Employee>();
		for (int index = 0; index < 16; index++) {
			var candidate = Employees.TYPE.get().create(level, EntitySpawnReason.COMMAND);
			assertNotNull(candidate);
			candidate.hire(core.facility(), owner.getUUID());
			candidate.setPos(Vec3.atBottomCenterOf(TERMINAL.north()));
			assertTrue(level.addFreshEntity(candidate));
			nearer.add(candidate);
		}
		var staff = Employees.available(owner, TERMINAL, core.facility());
		assertEquals(16, staff.size());
		assertFalse(staff.contains(employee));
		assertFalse(Employees.assign(owner, TERMINAL, employee.getUUID(), service, core, job));
		nearer.forEach(Employee::discard);
	}

	private static void checkReward(HeadlessTestServer server, ServerPlayer owner, ServerPlayer other, Employee employee) {
		var inventory = owner.getInventory();
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) inventory.setItem(slot, new ItemStack(Items.STONE, 64));
		inventory.setItem(0, new ItemStack(Items.DIAMOND, 63));
		Consumer<WorkCompletedEvent> reward = event -> {
			if (event.context().worker() == employee) event.grant(new ItemStack(Items.DIAMOND, 3));
		};
		NeoForge.EVENT_BUS.addListener(reward);
		try {
			server.tick(360);
		} finally {
			NeoForge.EVENT_BUS.unregister(reward);
		}
		assertEquals(64, inventory.countItem(Items.DIAMOND));
		var drops = server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(GATE).inflate(4),
				drop -> drop.getItem().is(Items.DIAMOND));
		assertEquals(1, drops.size());
		var drop = drops.getFirst();
		assertEquals(2, drop.getItem().getCount());
		assertEquals(owner.getUUID(), drop.getTarget());
		drop.setNoPickUpDelay();
		drop.playerTouch(other);
		assertEquals(0, other.getInventory().countItem(Items.DIAMOND));
		inventory.setItem(1, ItemStack.EMPTY);
		drop.playerTouch(owner);
		assertEquals(66, inventory.countItem(Items.DIAMOND));
		assertTrue(drop.isRemoved());
	}
}
