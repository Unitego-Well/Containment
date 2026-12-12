package org.unitego.containment;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FacilityServiceTest {
	private static final Identifier SPECIES = Identifier.parse("extra:orchid");
	private static final Identifier RULE = Identifier.parse("extra:crystal");
	private static final Identifier STAGE = Identifier.parse("extra:observe");
	private static final Identifier TYPE = Identifier.parse("extra:study");
	private static final DataComponentMap COMPONENTS = DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build();
	private static final ItemResolver ITEMS = id -> BuiltInRegistries.ITEM.getOptional(id)
			.filter(item -> item != Items.AIR).map(item -> Holder.direct(item, COMPONENTS));
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final ServerPlayer player = mock(ServerPlayer.class);
	private final ReloadableServerResources managers = mock(ReloadableServerResources.class);
	private final Inventory inventory = mock(Inventory.class);
	private final UUID worker = UUID.randomUUID();
	private final AtomicLong version = new AtomicLong(2);
	private final ItemStack[] slots = new ItemStack[Inventory.INVENTORY_SIZE];
	private FacilityService service;
	private Assignment assignment;

	@BeforeEach
	void setup() {
		var storage = mock(SavedDataStorage.class);
		var players = mock(PlayerList.class);
		var ledger = new FacilityLedger();
		doReturn(ledger).when(storage).computeIfAbsent(any());
		doReturn(true).when(server).isSameThread();
		doReturn(new MinecraftServer.ReloadableResources(null, managers)).when(server).getServerResources();
		doReturn(players).when(server).getPlayerList();
		doReturn(level).when(server).overworld();
		doReturn(level).when(server).getLevel(Level.OVERWORLD);
		when(level.getServer()).thenReturn(server);
		when(level.getDataStorage()).thenReturn(storage);
		when(level.dimension()).thenReturn(Level.OVERWORLD);
		when(level.getEntity(worker)).thenReturn(player);
		when(players.getPlayer(worker)).thenReturn(player);
		when(player.level()).thenReturn(level);
		when(player.getUUID()).thenReturn(worker);
		when(player.isAlive()).thenReturn(true);
		when(player.getRandom()).thenReturn(RandomSource.create(7));
		when(player.getInventory()).thenReturn(inventory);
		when(inventory.getMaxStackSize()).thenReturn(64);
		Arrays.fill(slots, ItemStack.EMPTY);
		when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
		when(inventory.removeItem(anyInt(), anyInt())).thenAnswer(call ->
				slots[call.getArgument(0, Integer.class)].split(call.getArgument(1, Integer.class)));
		doAnswer(call -> {
			slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
			return null;
		}).when(inventory).setItem(anyInt(), any());
		service = FacilityService.find(server).orElseThrow();
		assignment = new Assignment(service.create(player), UUID.randomUUID(), version.get(), SPECIES, TYPE);
	}

	private static ResourceManager pack(String folder, Identifier id, String json) {
		var manager = mock(ResourceManager.class);
		var resource = new Resource(mock(PackResources.class), () -> new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
		var path = id.withPath(folder + "/" + id.getPath() + ".json");
		when(manager.listResources(eq(folder), any())).thenReturn(Map.of(path, resource));
		return manager;
	}

	private void reload(int energy) {
		var programs = new WorkPrograms();
		var work = pack("containment/work_programs", SPECIES, """
				{"boxes":4,"preferences":{"extra:study":1.0},"energy_per_box":3,
				 "research_stages":[{"id":"extra:observe","points":4,"blueprints":["extra:crystal"]}]}
				""");
		programs.apply(programs.prepare(work, null), work, null);
		var rewards = new WorkRewards(ITEMS);
		var gift = pack("containment/work_rewards", RULE, """
				{"abnormality":"extra:orchid","chance":1,"rewards":[{"item":"missing:gift"}]}
				""");
		rewards.apply(rewards.prepare(gift, null), gift, null);
		var blueprints = new Blueprints(ITEMS);
		var recipes = pack("containment/blueprints", RULE, """
				{"abnormality":"extra:orchid","energy":%d,"output":"minecraft:diamond",
				 "ingredients":[{"item":"minecraft:iron_ingot","count":2},{"item":"minecraft:iron_ingot","count":1}]}
				""".formatted(energy));
		blueprints.apply(blueprints.prepare(recipes, null), recipes, null);
		doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
		doReturn(rewards).when(managers).getListener(WorkRewards.KEY);
		doReturn(blueprints).when(managers).getListener(Blueprints.KEY);
	}

	private boolean start() {
		return service.start(player, player, assignment, (entity, unit, claim) ->
				version.get() == claim ? SiteStatus.ACTIVE : SiteStatus.INVALID);
	}

	private void advance(int count) {
		var event = new ServerTickEvent.Post(() -> true, server);
		for (int tick = 0; tick < count; tick++) StandaloneFacilities.tick(event);
	}

	private static ItemStack stack(Item item, int count) {
		return new ItemStack(Holder.direct(item, COMPONENTS), count);
	}

	@Test
	void catalogAndOptionalProvidersWorkWithoutTheLegacyHost() {
		var coordinates = System.getProperty("containment.testMods", "");
		boolean catalog = coordinates.contains(":EGO-Abnormalities:");
		boolean gifts = coordinates.contains(":EGO-Curios:");
		boolean equipment = coordinates.contains(":EGO-Equipment:");
		assertFalse(ModList.get().isLoaded("lobecorp"));
		assertEquals(catalog, ModList.get().isLoaded("ego_abnormalities"));
		assertEquals(gifts, ModList.get().isLoaded("ego_curios"));
		assertEquals(equipment, ModList.get().isLoaded("ego_equipment"));
		reload(8);
		var species = Identifier.parse("lobecorp:der_freischutz");
		var weapon = Identifier.parse("lobecorp:magic_bullet_weapon");
		var charm = Identifier.parse("lobecorp:magic_bullet_curios");
		var facility = assignment.facility();
		assignment = new Assignment(facility, assignment.unit(), 2, species, Identifier.parse("lobecorp:instinct"));
		assertEquals(catalog, service.program(species).isPresent());
		assertTrue(service.beginShift(player, facility, 90));
		if (!catalog) {
			assertFalse(start());
			assertTrue(service.available(player, facility, species).isEmpty());
			return;
		}
		var deterministic = mock(RandomSource.class);
		when(player.getRandom()).thenReturn(deterministic);
		when(inventory.add(any(ItemStack.class))).thenAnswer(call -> {
			ItemStack gift = call.getArgument(0);
			assertEquals(charm, BuiltInRegistries.ITEM.getKey(gift.getItem()));
			gift.setCount(0);
			return true;
		});
		for (int session = 0; session < 5; session++) {
			assertTrue(start());
			advance(280);
		}
		verify(inventory, times(gifts ? 5 : 0)).add(any(ItemStack.class));
		assertEquals(90, service.progress(player, facility, species).orElseThrow().pendingEnergy());
		assertTrue(service.settleShift(player, facility));
		for (var stage : service.program(species).orElseThrow().stages()) {
			assertTrue(service.unlock(player, facility, species, stage.id()));
		}
		var recipes = service.available(player, facility, species);
		assertEquals(equipment ? 2 : 0, recipes.size());
		if (!equipment) return;
		slots[0] = stack(Items.COPPER_INGOT, 8);
		assertTrue(service.manufacture(player, facility, weapon, recipes.get(weapon)));
		assertEquals(weapon, BuiltInRegistries.ITEM.getKey(slots[0].getItem()));
		var progress = service.progress(player, facility, species).orElseThrow();
		assertEquals(42, progress.settledEnergy());
		assertEquals(11, progress.researchPoints());
	}

	@Test
	void emergencyTerminationKeepsResearchButCancelsWorkAndPendingEnergy() {
		reload(8);
		var facility = assignment.facility();
		assertTrue(service.beginShift(player, facility, 24));
		assertTrue(start());
		advance(280);
		assertTrue(start());
		assertFalse(service.terminateShift(player, facility, -1));
		assertTrue(service.terminateShift(player, facility, 0));
		assertTrue(service.beginShift(player, facility, 24));
		advance(280);
		var state = service.progress(player, facility, SPECIES).orElseThrow();
		assertEquals(0, state.pendingEnergy());
		assertEquals(4, state.researchPoints());
		assertTrue(start());
	}

	@Test
	void noPartialChargesAndFreedMaterialSlotReceivesOutput() {
		reload(8);
		var facility = assignment.facility();
		assertTrue(service.beginShift(player, facility, 12));
		assertTrue(start());
		advance(280);
		assertTrue(service.unlock(player, facility, SPECIES, STAGE));
		var recipe = service.available(player, facility, SPECIES).get(RULE);
		Arrays.setAll(slots, slot -> stack(Items.DIRT, 64));
		slots[2] = stack(Items.IRON_INGOT, 3);
		assertFalse(service.manufacture(player, facility, RULE, recipe));
		assertEquals(3, slots[2].getCount());
		assertTrue(service.settleShift(player, facility));
		slots[2] = stack(Items.IRON_INGOT, 2);
		assertFalse(service.manufacture(player, facility, RULE, recipe));
		assertEquals(2, slots[2].getCount());
		slots[2] = stack(Items.IRON_INGOT, 4);
		assertFalse(service.manufacture(player, facility, RULE, recipe));
		assertEquals(4, slots[2].getCount());
		assertEquals(12, service.progress(player, facility, SPECIES).orElseThrow().settledEnergy());
		slots[2] = stack(Items.IRON_INGOT, 2);
		slots[7] = stack(Items.IRON_INGOT, 2);
		assertTrue(service.manufacture(player, facility, RULE, recipe));
		assertTrue(slots[2].is(Items.DIAMOND));
		assertEquals(1, slots[7].getCount());
		assertEquals(4, service.progress(player, facility, SPECIES).orElseThrow().settledEnergy());
	}

	@Test
	void invalidPackNamesTheBrokenFileAndKeepsThePreviousRules() {
		reload(8);
		var manager = pack("containment/work_programs", SPECIES, """
				{"boxes":0,"preferences":{"extra:study":1.0}}
				""");
		var error = assertThrows(IllegalArgumentException.class, () -> new WorkPrograms().prepare(manager, null));
		assertTrue(error.getMessage().contains("extra:containment/work_programs/orchid.json"));
		assertEquals(4, service.program(SPECIES).orElseThrow().boxes());
	}

	@Test
	void completionDeliversOneGiftAndSkipsMissingItemsBeforeDrawing() {
		reload(8);
		var manager = pack("containment/work_rewards", RULE, """
				{"abnormality":"extra:orchid","chance":1,"rewards":[{"item":"missing:gift","weight":90},
				 {"item":"minecraft:diamond","count":2}]}
				""");
		var rewards = new WorkRewards(ITEMS);
		rewards.apply(rewards.prepare(manager, null), manager, null);
		doReturn(rewards).when(managers).getListener(WorkRewards.KEY);
		when(inventory.add(any(ItemStack.class))).thenAnswer(call -> {
			ItemStack gift = call.getArgument(0);
			slots[0] = gift.copy();
			gift.setCount(0);
			return true;
		});
		assertTrue(service.beginShift(player, assignment.facility(), 12));
		assertTrue(start());
		advance(560);
		verify(inventory, times(1)).add(any(ItemStack.class));
		assertTrue(slots[0].is(Items.DIAMOND));
		assertEquals(2, slots[0].getCount());
	}

	@Test
	void staleSpecimenAndResourceReloadDiscardOutstandingWork() {
		assertFalse(ModList.get().isLoaded("lobecorp"));
		reload(8);
		assertTrue(service.beginShift(player, assignment.facility(), 12));
		assertTrue(start());
		advance(279);
		version.incrementAndGet();
		advance(1);
		assertEquals(0, service.progress(player, assignment.facility(), SPECIES).orElseThrow().pendingEnergy());
		assertFalse(start());
		assignment = new Assignment(assignment.facility(), assignment.unit(), version.get(), SPECIES, TYPE);
		assertTrue(start());
		advance(279);
		reload(10);
		advance(1);
		assertEquals(0, service.progress(player, assignment.facility(), SPECIES).orElseThrow().researchPoints());
		assertTrue(start());
		assertTrue(service.cancel(player, assignment.facility(), assignment.unit()));
	}

	@Test
	void standalonePackCanSettleUnlockAndRejectAStaleQuote() {
		reload(8);
		var facility = assignment.facility();
		assertFalse(start());
		assertTrue(service.beginShift(player, facility, 12));
		assertTrue(start());
		assertFalse(start());
		advance(300);
		assertEquals(12, service.progress(player, facility, SPECIES).orElseThrow().pendingEnergy());
		assertTrue(service.available(player, facility, SPECIES).isEmpty());
		assertTrue(service.unlock(player, facility, SPECIES, STAGE));
		assertTrue(service.settleShift(player, facility));
		var quote = service.available(player, facility, SPECIES).get(RULE);
		assertEquals(8, quote.energy());
		reload(11);
		assertFalse(service.manufacture(player, facility, RULE, quote));
		assertTrue(BuiltInRegistries.ITEM.getOptional(quote.output()).isPresent());
		assertEquals(12, service.progress(player, facility, SPECIES).orElseThrow().settledEnergy());
		verify(inventory, never()).removeItem(anyInt(), anyInt());
	}
}
