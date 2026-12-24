package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.CustomClickActionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.Remains;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.containment.FacilityRules;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.ToolProgram;

import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkProgram;

import org.unitego.seedoflight.api.containment.WorkRisk;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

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
		doReturn(new FacilitySettings()).when(managers).getListener(FacilitySettings.KEY);
		doReturn(ledger).when(storage).computeIfAbsent(any());
		doReturn(new WildClaims(Map.of())).when(storage).get(WildClaims.TYPE);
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
		when(player.getMainHandItem()).thenReturn(ItemStack.EMPTY);
		when(player.getPersistentData()).thenReturn(new CompoundTag());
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
		reload(energy, SPECIES);
	}

	private void reload(int energy, Identifier species) {
		var tools = new ToolPrograms(ITEMS);
		tools.apply(Map.of(), null, null);
		doReturn(tools).when(managers).getListener(ToolPrograms.KEY);
		var programs = new WorkPrograms();
		var work = pack("containment/work_programs", species, """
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
				{"abnormality":"%s","energy":%d,"output":"minecraft:diamond",
				 "ingredients":[{"item":"minecraft:iron_ingot","count":2},{"item":"minecraft:iron_ingot","count":1}]}
				""".formatted(species, energy));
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

	static <T> void withSetting(String key, T defaultValue, Consumer<ModConfigSpec.ConfigValue<T>> test) {
		try (var config = new ServerConfigScope()) {
			test.accept(config.setting(key, defaultValue));
		}
	}

	@Test void cloneReadsCurrentDeathPenaltyOnlyForBasePointsAndOnlyOnDeath() {
		assertEquals(0.0, service.deathAttributePenalty());
		var original = mock(ServerPlayer.class);
		var previous = new AttributeInstance(CombatAttributes.FORTITUDE, ignored -> {});
		previous.setBaseValue(22.5);
		var bonus = new AttributeModifier(Identifier.parse("test:training"), 4, AttributeModifier.Operation.ADD_VALUE);
		previous.addPermanentModifier(bonus);
		when(original.getAttribute(CombatAttributes.FORTITUDE)).thenReturn(previous);
		var copied = new AttributeInstance(CombatAttributes.FORTITUDE, ignored -> {});
		var health = new AttributeInstance(Attributes.MAX_HEALTH, ignored -> {});
		when(player.getAttribute(CombatAttributes.FORTITUDE)).thenReturn(copied);
		when(player.getAttribute(Attributes.MAX_HEALTH)).thenReturn(health);
		var derived = Identifier.parse("lobecorp:virtue/fortitude");
		withSetting("death_attribute_penalty", 0.0, penalty -> {
			assertFalse(penalty.getSpec().test(-0.01));
			assertFalse(penalty.getSpec().test(1.01));
			NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(player, original, true));
			assertEquals(22.5, copied.getBaseValue());
			penalty.set(0.25);
			NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(player, original, true));
			assertEquals(16.875, copied.getBaseValue());
			assertEquals(20.875, health.getModifier(derived).amount());
			penalty.set(1.0);
			NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(player, original, false));
			assertEquals(22.5, copied.getBaseValue());
			assertEquals(26.5, health.getModifier(derived).amount());
			NeoForge.EVENT_BUS.post(new PlayerEvent.Clone(player, original, true));
			assertEquals(0, copied.getBaseValue());
			assertEquals(Set.of(bonus), copied.getPermanentModifiers());
			assertEquals(4, health.getModifier(derived).amount());
			assertEquals(22.5, previous.getBaseValue());
		});
	}

	@Test void onlyKilledSerializableMobsBecomeRemains() {
		var mob = mock(Mob.class);
		when(mob.level()).thenReturn(level);
		when(mob.getPersistentData()).thenReturn(new CompoundTag());
		when(mob.getUUID()).thenReturn(UUID.randomUUID());
		when(mob.getEncodeId()).thenReturn("minecraft:cow");
		var remains = mock(Remains.class);
		try (var snapshots = mockStatic(Remains.class)) {
			snapshots.when(() -> Remains.capture(level, mob)).thenReturn(remains);
			for (var reason : Entity.RemovalReason.values()) {
				when(mob.getRemovalReason()).thenReturn(reason);
				WildClaims.removed(new EntityLeaveLevelEvent(mob, level));
			}
			when(mob.getRemovalReason()).thenReturn(Entity.RemovalReason.KILLED);
			when(mob.getEncodeId()).thenReturn(null);
			WildClaims.removed(new EntityLeaveLevelEvent(mob, level));
			when(player.getRemovalReason()).thenReturn(Entity.RemovalReason.KILLED);
			WildClaims.removed(new EntityLeaveLevelEvent(player, level));
			snapshots.verify(() -> Remains.capture(level, mob));
			snapshots.verifyNoMoreInteractions();
			verify(level).addFreshEntity(remains);
		}
	}

	@Nested
	class ServerSettings {
		private final FacilitySettings facility = new FacilitySettings();
		private final ChallengeSettings challenges = new ChallengeSettings();

		@BeforeEach void loadRules() {
			doReturn(facility).when(managers).getListener(FacilitySettings.KEY);
			doReturn(challenges).when(managers).getListener(ChallengeSettings.KEY);
			facility.apply(Map.of(), null, null);
			challenges.apply(Map.of(), null, null);
		}

		private void checkRange(ModConfigSpec.ConfigValue<Integer> setting, int minimum) {
			assertFalse(setting.getSpec().test(minimum - 1));
			assertTrue(setting.getSpec().test(minimum));
			assertTrue(setting.getSpec().test(Integer.MAX_VALUE));
		}

		@Test void reloadBeforeServerConfigUsesDefaultsThenTracksAllSevenLiveValues() {
			var rules = FacilitySettings.get(server);
			assertEquals(1200, rules.relocationCooldown());
			assertEquals(2400, rules.meltdownInterval());
			assertEquals(1200, rules.meltdownDuration());
			assertEquals(10, rules.incidents().meltdownPenalty());
			assertEquals(30, rules.extractEnergy());
			assertEquals(Mode.ORDEAL.defaults, ChallengeSettings.get(server, Mode.ORDEAL));
			try (var config = new ServerConfigScope()) {
				var cooldown = config.setting("migration_cooldown", 1200);
				var interval = config.setting("meltdown_interval_ticks", 2400);
				var duration = config.setting("meltdown_duration_ticks", 1200);
				var penalty = config.setting("meltdown_energy_penalty", 10);
				var price = config.setting("extraction_cost", 30);
				var enabled = config.setting("enable_meltdown_ordeals", false);
				var threshold = config.setting("ordeal_meltdown_threshold", 3);
				for (var setting : List.of(cooldown, penalty, price)) checkRange(setting, 0);
				for (var setting : List.of(interval, duration, threshold)) checkRange(setting, 1);
				cooldown.set(0);
				interval.set(1);
				duration.set(19);
				penalty.set(0);
				price.set(0);
				enabled.set(true);
				threshold.set(Integer.MAX_VALUE);
				assertEquals(0, rules.relocationCooldown());
				assertEquals(1, rules.meltdownInterval());
				assertEquals(19, rules.meltdownDuration());
				assertEquals(0, rules.incidents().meltdownPenalty());
				assertEquals(0, rules.extractEnergy());
				assertTrue(ChallengeSettings.get(server, Mode.ORDEAL).enabled());
				assertEquals(Integer.MAX_VALUE, ChallengeSettings.get(server, Mode.ORDEAL).meltdownThreshold());
				assertEquals(Mode.MEMORY.defaults, ChallengeSettings.get(server, Mode.MEMORY));
			}
			assertEquals(2400, rules.meltdownInterval());
			assertEquals(Mode.ORDEAL.defaults, ChallengeSettings.get(server, Mode.ORDEAL));
		}

		@Test void packReplacesTheWholeJavaRuleAndRemovingOverridesRestoresLiveConfig() {
			var preset = new FacilityRules(4, 8, 13, 2, 40, 60, 100, 80, 6);
			Consumer<FacilityRules.Configure> costs = event -> event.set(preset);
			Consumer<ChallengeRules.Configure> ordeal = event -> event.set(Mode.ORDEAL, Mode.ORDEAL.defaults);
			try (var config = new ServerConfigScope()) {
				var price = config.setting("extraction_cost", 30);
				price.set(7);
				config.setting("migration_cooldown", 1200).set(0);
				config.setting("meltdown_interval_ticks", 2400).set(1);
				config.setting("meltdown_duration_ticks", 1200).set(2);
				config.setting("meltdown_energy_penalty", 10).set(6);
				config.setting("enable_meltdown_ordeals", false).set(true);
				config.setting("ordeal_meltdown_threshold", 3).set(1);
				NeoForge.EVENT_BUS.addListener(FacilityRules.Configure.class, costs);
				NeoForge.EVENT_BUS.addListener(ChallengeRules.Configure.class, ordeal);
				try {
					loadRules();
					assertEquals(13, facility.extractEnergy());
					assertEquals(40, facility.meltdownInterval());
					assertEquals(60, facility.meltdownDuration());
					assertEquals(80, facility.relocationCooldown());
					assertEquals(10, facility.incidents().meltdownPenalty());
					assertEquals(Mode.ORDEAL.defaults, ChallengeSettings.get(server, Mode.ORDEAL));
					var pack = pack("containment/facility_rules", Identifier.parse("lobecorp:default"), """
							{"extract_energy":30,"meltdown_duration":20,"incidents":{"meltdown_penalty":9}}
							""");
					facility.apply(facility.prepare(pack, null), pack, null);
					var events = pack("containment/challenges", Mode.ORDEAL.id, """
							{"enabled":true,"duration":400,"width":20,"quota":2,"meltdown_threshold":5}
							""");
					challenges.apply(challenges.prepare(events, null), events, null);
					price.set(11);
					assertEquals(30, facility.extractEnergy());
					assertEquals(2400, facility.meltdownInterval());
					assertEquals(20, facility.meltdownDuration());
					assertEquals(1200, facility.relocationCooldown());
					assertEquals(9, facility.incidents().meltdownPenalty());
					assertEquals(5, ChallengeSettings.get(server, Mode.ORDEAL).meltdownThreshold());
					assertEquals(400, ChallengeSettings.get(server, Mode.ORDEAL).duration());
					loadRules();
					assertEquals(13, facility.extractEnergy());
					assertFalse(ChallengeSettings.get(server, Mode.ORDEAL).enabled());
				} finally {
					NeoForge.EVENT_BUS.unregister(ordeal);
					NeoForge.EVENT_BUS.unregister(costs);
				}
				loadRules();
				assertEquals(11, facility.extractEnergy());
				assertTrue(ChallengeSettings.get(server, Mode.ORDEAL).enabled());
				assertEquals(1, ChallengeSettings.get(server, Mode.ORDEAL).meltdownThreshold());
			}
		}

		@Test void invalidShortPackTimingStillRejectsTheEntireFile() {
			for (var key : List.of("meltdown_interval", "meltdown_duration")) {
				var invalid = pack("containment/facility_rules", Identifier.parse("lobecorp:default"), "{\"" + key + "\":19}");
				var error = assertThrows(IllegalArgumentException.class, () -> facility.prepare(invalid, null));
				assertTrue(error.getMessage().contains("lobecorp:containment/facility_rules/default.json"));
			}
		}
	}

	@Nested
	class Stations {
		private static final BlockPos DOOR = new BlockPos(3, 1, 0);
		private static final BlockPos OUTSIDE = new BlockPos(3, 1, -1);
		private static final BlockPos INSIDE = new BlockPos(3, 1, 1);
		private static final Identifier COW = Identifier.parse("minecraft:cow");
		private final LivingEntity specimen = mock(LivingEntity.class);
		private final Map<BlockPos, BlockState> blocks = new HashMap<>();
		private final Map<BlockPos, StationNode> nodes = new HashMap<>();
		private StationNode core;
		private StationNode terminal;
		private StationNode console;
		private StationNode bench;
		private MultiActionDialog panel;

		@BeforeAll static void bindTestComponents() {
			FacilityBlocks.EGG.get().builtInRegistryHolder().bindComponents(COMPONENTS);
		}

		@AfterAll static void releaseTestComponents() {
			FacilityBlocks.EGG.get().builtInRegistryHolder().bindComponents(null);
		}

		@BeforeEach
		void room() {
			reload(8, COW);
			when(player.damageSources()).thenReturn(mock(DamageSources.class, RETURNS_MOCKS));
			when(level.getRandom()).thenReturn(RandomSource.create(0));
			when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
			when(level.getBlockState(any())).thenAnswer(call -> blocks.getOrDefault(call.getArgument(0), Blocks.STONE.defaultBlockState()));
			when(level.getBlockEntity(any())).thenAnswer(call -> nodes.get(call.getArgument(0)));
			doAnswer(call -> {
				Holder<Dialog> holder = call.getArgument(0);
				panel = assertInstanceOf(MultiActionDialog.class, holder.value());
				return null;
			}).when(player).openDialog(any());
			var id = UUID.randomUUID();
			when(specimen.getUUID()).thenReturn(id);
			when(specimen.getPersistentData()).thenReturn(new CompoundTag());
			doReturn(EntityType.COW).when(specimen).getType();
			when(specimen.isAlive()).thenReturn(true);
			when(specimen.blockPosition()).thenReturn(new BlockPos(3, 1, 3));
			when(level.getEntity(id)).thenReturn(specimen);
			when(level.getEntitiesOfClass(eq(LivingEntity.class), any(), any())).thenAnswer(call -> {
				Predicate<LivingEntity> filter = call.getArgument(2);
				return filter.test(specimen) ? List.of(specimen) : List.of();
			});
			for (var pos : BlockPos.betweenClosed(1, 1, 1, 5, 4, 5)) blocks.put(pos.immutable(), Blocks.AIR.defaultBlockState());
			blocks.put(OUTSIDE, Blocks.AIR.defaultBlockState());
			blocks.put(OUTSIDE.above(), Blocks.AIR.defaultBlockState());
			door(Direction.SOUTH, false);
			move(OUTSIDE);
			core = place(FacilityBlocks.CORE.get(), new BlockPos(2, 1, 0));
			terminal = place(FacilityBlocks.TERMINAL.get(), new BlockPos(4, 1, 0));
			console = place(FacilityBlocks.CONSOLE.get(), new BlockPos(5, 1, 0));
			bench = place(FacilityBlocks.BENCH.get(), new BlockPos(1, 1, 0));
			for (var station : List.of(terminal, console, bench)) bind(station);
		}

		private void bind(StationNode station) {
			var linker = stack(FacilityBlocks.LINKER.get(), 1);
			core.link(player, linker);
			assertEquals(core.link(), linker.get(FacilityBlocks.LINK.get()));
			station.link(player, linker);
			assertFalse(linker.has(FacilityBlocks.LINK.get()));
		}

		private StationNode place(StationBlock block, BlockPos pos) {
			var state = block.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
			var node = (StationNode) block.newBlockEntity(pos, state);
			blocks.put(pos, state);
			nodes.put(pos, node);
			node.setLevel(level);
			node.initialize(player);
			return node;
		}

		private void door(Direction direction, boolean open) {
			door(DOOR, direction, open);
		}

		private void door(BlockPos position, Direction direction, boolean open) {
			var state = FacilityBlocks.DOOR.get().defaultBlockState().setValue(DoorBlock.FACING, direction).setValue(DoorBlock.OPEN, open);
			blocks.put(position, state.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
			blocks.put(position.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		}

		private void move(BlockPos pos) {
			when(player.position()).thenReturn(Vec3.atCenterOf(pos));
			when(player.blockPosition()).thenReturn(pos);
		}

		private CompoundTag choice(StationNode station, int index) {
			panel = null;
			StationDialogs.open(player, station);
			assertNotNull(panel);
			var action = assertInstanceOf(CustomAll.class, panel.actions().get(index).action().orElseThrow());
			assertEquals(Identifier.parse("containment:station"), action.id());
			return action.additions().orElseThrow().copy();
		}

		private void click(CompoundTag tag) {
			var event = new CustomClickActionEvent(player, player.getGameProfile(), Identifier.parse("containment:station"), tag);
			assertTrue(NeoForge.EVENT_BUS.post(event).isCanceled());
		}

		private void reserve() {
			click(choice(core, 0));
			assertEquals(COW, core.claim().species());
			var begin = choice(console, 0);
			begin.putString("target", "12");
			click(begin);
			click(choice(terminal, 0));
			assertTrue(service.status(player, core.facility(), core.link().unit()).orElseThrow().paused());
		}

		private FacilityVisit beginVisit() {
			when(specimen.blockPosition()).thenReturn(OUTSIDE);
			var begin = choice(console, 0);
			begin.putString("target", "12");
			click(begin);
			var visit = FacilityLedger.get(server).visit(worker, core.facility());
			assertNotNull(visit);
			assertEquals(core.link(), visit.core());
			return visit;
		}

		private FacilityLedger reloadVisits() {
			var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, FacilityLedger.get(server)).getOrThrow();
			var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
			var storage = level.getDataStorage();
			doReturn(restored).when(storage).computeIfAbsent(any());
			core.onLoad();
			return restored;
		}

		@Test void visitSurvivesReloadAndFullInventoryThenIssuesOneFreeEggWithoutTakingTheExtractionChoice() {
			var visit = beginVisit();
			var facility = core.facility();
			assertFalse(service.beginShift(player, facility, 5));
			var ledger = reloadVisits();
			assertEquals(visit, ledger.visit(worker, facility));
			assertTrue(ledger.extract(worker, facility, List.of(COW), 0));
			Arrays.setAll(slots, index -> stack(Items.EMERALD, 64));
			click(choice(console, 2));
			assertEquals(visit, ledger.visit(worker, facility));
			assertNull(ledger.intake(worker, facility).egg(visit.id()));
			slots[7] = ItemStack.EMPTY;
			var approve = choice(console, 2);
			click(approve);
			var egg = slots[7].get(FacilityBlocks.TOKEN.get());
			assertNotNull(egg);
			assertEquals(visit.species(), egg.species());
			assertEquals(1, slots[7].getCount());
			assertEquals(64, slots[0].getCount());
			slots[8] = ItemStack.EMPTY;
			click(approve);
			var restored = reloadVisits();
			assertNull(restored.visit(worker, facility));
			assertFalse(SpecimenIntake.approveVisit(player, facility, visit.id()));
			assertTrue(slots[8].isEmpty());
			var intake = restored.intake(worker, facility);
			assertEquals(List.of(COW), intake.options());
			assertEquals(egg, intake.egg(visit.id()));
			assertTrue(intake.consume(egg));
			assertFalse(intake.consume(egg));
		}

		@Test void approvalRechecksAnEmptyLoadedSealedRoomEvenWhenTheConsoleUsesAnotherCore() {
			var other = place(FacilityBlocks.CORE.get(), new BlockPos(7, 1, 0));
			bind(other);
			var linker = stack(FacilityBlocks.LINKER.get(), 1);
			other.link(player, linker);
			console.link(player, linker);
			assertSame(other, console.core(player));
			var visit = beginVisit();
			var ledger = FacilityLedger.get(server);
			var facility = core.facility();
			var stale = choice(console, 2);
			when(specimen.blockPosition()).thenReturn(INSIDE);
			click(stale);
			assertEquals(visit, ledger.visit(worker, facility));
			when(specimen.blockPosition()).thenReturn(OUTSIDE);
			door(Direction.SOUTH, true);
			click(choice(console, 2));
			door(Direction.SOUTH, false);
			when(level.isLoaded(core.getBlockPos())).thenReturn(false);
			click(choice(console, 2));
			when(level.isLoaded(core.getBlockPos())).thenReturn(true);
			assertEquals(visit, ledger.visit(worker, facility));
			var removed = choice(console, 2);
			core.preRemoveSideEffects(core.getBlockPos(), core.getBlockState());
			click(removed);
			assertNull(ledger.visit(worker, facility));
			assertNull(ledger.intake(worker, facility).egg(visit.id()));
			assertTrue(slots[0].isEmpty());
		}

		@Test void occupiedOrOpenRoomsNeverGenerateLateVisits() {
			choice(console, 0);
			var facility = core.facility();
			var ledger = FacilityLedger.get(server);
			assertTrue(service.beginShift(player, facility, 12));
			assertNull(ledger.visit(worker, facility));
			assertTrue(service.terminateShift(player, facility, 0));
			when(specimen.blockPosition()).thenReturn(OUTSIDE);
			door(Direction.SOUTH, true);
			assertTrue(service.beginShift(player, facility, 12));
			door(Direction.SOUTH, false);
			choice(console, 0);
			assertNull(ledger.visit(worker, facility));
		}

		@Test void visitChecksCapacityAndTheLiveCatalogAgainButRejectionAlwaysRemainsAvailable() {
			var visit = beginVisit();
			var facility = core.facility();
			var ledger = FacilityLedger.get(server);
			var link = new StationNode.Link(GlobalPos.of(Level.NETHER, BlockPos.ZERO), UUID.randomUUID());
			var occupied = new RoomOccupancy(link, UUID.randomUUID(), UUID.randomUUID(), 1, false);
			ledger.occupy(facility, occupied);
			try (var config = new ServerConfigScope()) {
				config.setting("facility_capacity", 24).set(1);
				click(choice(console, 2));
				assertEquals(visit, ledger.visit(worker, facility));
			}
			assertTrue(ledger.releaseRoom(facility, occupied));
			doReturn(new WorkPrograms()).when(managers).getListener(WorkPrograms.KEY);
			doReturn(new ToolPrograms(ITEMS)).when(managers).getListener(ToolPrograms.KEY);
			click(choice(console, 2));
			assertEquals(visit, ledger.visit(worker, facility));
			click(choice(console, 3));
			assertNull(ledger.visit(worker, facility));
			assertTrue(slots[0].isEmpty());
		}

		@Test void rejectionSettlementAndEmergencyStopRetireOnlyTheCurrentVisit() {
			var first = beginVisit();
			var facility = core.facility();
			var ledger = FacilityLedger.get(server);
			assertFalse(ledger.rejectVisit(UUID.randomUUID(), facility, first.id()));
			assertFalse(ledger.rejectVisit(worker, facility, UUID.randomUUID()));
			var reject = choice(console, 3);
			click(reject);
			click(reject);
			assertNull(ledger.visit(worker, facility));
			assertFalse(SpecimenIntake.approveVisit(player, facility, first.id()));
			assertTrue(service.terminateShift(player, facility, 0));
			var second = beginVisit();
			assertFalse(ledger.rejectVisit(worker, facility, first.id()));
			assertFalse(service.settleShift(player, facility));
			assertEquals(second, ledger.visit(worker, facility));
			assertTrue(ledger.convert(worker, facility, 12));
			assertTrue(service.settleShift(player, facility));
			assertNull(ledger.visit(worker, facility));
			var third = beginVisit();
			assertTrue(service.terminateShift(player, facility, 0));
			assertNull(reloadVisits().visit(worker, facility));
			assertFalse(SpecimenIntake.approveVisit(player, facility, third.id()));
			assertTrue(slots[0].isEmpty());
		}

		private void loadNonEscapableProgram() {
			var programs = new WorkPrograms();
			var data = pack("containment/work_programs", COW, """
					{"boxes":1,"preferences":{"extra:study":0},"risk":{"counter":1,"escapable":false}}
					""");
			programs.apply(programs.prepare(data, null), data, null);
			doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
		}

		@Test void savedMeltdownsKeepTheirDeadlineButChargeTheLivePenaltyOnlyOnce() {
			loadNonEscapableProgram();
			doReturn(new ChallengeSettings()).when(managers).getListener(ChallengeSettings.KEY);
			core.ensureFacility(player, service);
			assertTrue(core.register(level, service));
			var account = core.facility();
			var unit = core.link().unit();
			try (var config = new ServerConfigScope()) {
				var interval = config.setting("meltdown_interval_ticks", 2400);
				var duration = config.setting("meltdown_duration_ticks", 1200);
				var penalty = config.setting("meltdown_energy_penalty", 10);
				interval.set(1);
				duration.set(7);
				when(level.getGameTime()).thenReturn(99L);
				assertTrue(service.beginShift(player, account, 50));
				var ledger = FacilityLedger.get(server);
				assertTrue(ledger.convert(worker, account, 17));
				core.tickCore();
				assertEquals(0, ledger.deadline(account, unit));
				when(level.getGameTime()).thenReturn(100L);
				core.tickCore();
				assertEquals(107, ledger.deadline(account, unit));
				var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
				interval.set(41);
				duration.set(3);
				penalty.set(4);
				var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
				var storage = level.getDataStorage();
				doReturn(restored).when(storage).computeIfAbsent(any());
				assertEquals(107, restored.deadline(account, unit));
				when(level.getGameTime()).thenReturn(120L);
				core.tickCore();
				assertNotNull(core.claim());
				assertEquals(13, service.progress(player, account, COW).orElseThrow().pendingEnergy());
				assertEquals(0, restored.deadline(account, unit));
				when(level.getGameTime()).thenReturn(140L);
				core.tickCore();
				assertEquals(143, restored.deadline(account, unit));
				penalty.set(Integer.MAX_VALUE);
				when(level.getGameTime()).thenReturn(160L);
				core.tickCore();
				assertEquals(0, service.progress(player, account, COW).orElseThrow().pendingEnergy());
				when(level.getGameTime()).thenReturn(180L);
				core.tickCore();
				assertEquals(0, restored.deadline(account, unit));
				when(level.getGameTime()).thenReturn(200L);
				core.tickCore();
				assertEquals(203, restored.deadline(account, unit));
			}
		}

		@Test void failedWorkAtZeroChargesOnlyNonEscapableSpecimensWithoutAMeltdown() {
			loadNonEscapableProgram();
			reserve();
			assertTrue(FacilityLedger.get(server).convert(worker, core.facility(), 11));
			try (var config = new ServerConfigScope()) {
				config.setting("meltdown_energy_penalty", 10).set(3);
				move(INSIDE);
				advance(280);
				assertNotNull(core.claim());
				assertEquals(8, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
			}
		}

		@Test void legacyShiftOnlySeedsMissingTimesAndKeepsPaidExtractionAndOrdealProgress() {
			var old = new CompoundTag();
			old.store("supervisor", UUIDUtil.CODEC, worker);
			old.putBoolean("shift_active", true);
			old.putLong("energy_target", 30);
			old.putLong("pending_shift_energy", 11);
			old.putLong("settled_energy", 5);
			old.put("research", new CompoundTag());
			old.putInt("meltdown_level", 2);
			old.store("extraction_choices", Identifier.CODEC.listOf(), List.of(COW));
			old.putLong("extraction_paid_cost", 18);
			var ledger = FacilityLedger.get(server);
			var missing = UUID.randomUUID();
			var scheduled = UUID.randomUUID();
			var tools = ToolPrograms.current(server);
			var legacy = new LegacyFacilities(new CompoundTag());
			assertTrue(ledger.importAccount(missing, worker, old, tools, legacy));
			old.putLong("next_meltdown_game_time", 105);
			assertTrue(ledger.importAccount(scheduled, worker, old, tools, legacy));
			try (var config = new ServerConfigScope()) {
				config.setting("meltdown_interval_ticks", 2400).set(12);
				config.setting("meltdown_duration_ticks", 1200).set(4);
				config.setting("extraction_cost", 30).set(1);
				config.setting("ordeal_meltdown_threshold", 3).set(2);
				doReturn(new ChallengeSettings()).when(managers).getListener(ChallengeSettings.KEY);
				var unit = core.link().unit();
				assertTrue(ledger.eligible(worker, scheduled, ChallengeSettings.get(server, Mode.ORDEAL).meltdownThreshold()));
				assertFalse(ledger.schedule(missing, unit, 100));
				assertFalse(ledger.schedule(missing, unit, 111));
				assertTrue(ledger.schedule(missing, unit, 112));
				assertEquals(116, ledger.deadline(missing, unit));
				assertFalse(ledger.schedule(scheduled, unit, 104));
				assertTrue(ledger.schedule(scheduled, unit, 105));
				assertEquals(109, ledger.deadline(scheduled, unit));
				assertTrue(ledger.refundMissing(worker, scheduled, List.of()));
				assertEquals(23, service.progress(player, scheduled, COW).orElseThrow().settledEnergy());
			}
		}

		@Test void extractionRefundsThePriceActuallyPaidBeforeConfigChanged() {
			var account = assignment.facility();
			var ledger = FacilityLedger.get(server);
			assertTrue(service.beginShift(player, account, 20));
			assertTrue(ledger.convert(worker, account, 20));
			assertTrue(service.settleShift(player, account));
			try (var config = new ServerConfigScope()) {
				var cost = config.setting("extraction_cost", 30);
				assertFalse(SpecimenIntake.extract(player, account));
				cost.set(13);
				assertTrue(SpecimenIntake.extract(player, account));
				assertEquals(7, service.progress(player, account, COW).orElseThrow().settledEnergy());
				var saved = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
				cost.set(0);
				var restored = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
				var storage = level.getDataStorage();
				doReturn(restored).when(storage).computeIfAbsent(any());
				assertEquals(13, restored.intake(worker, account).paid());
				assertTrue(restored.refundMissing(worker, account, List.of()));
				assertFalse(restored.refundMissing(worker, account, List.of()));
				assertTrue(SpecimenIntake.extract(player, account));
				assertEquals(0, restored.intake(worker, account).paid());
				assertEquals(20, service.progress(player, account, COW).orElseThrow().settledEnergy());
			}
		}

		@Test void ordealChecksLiveThresholdButKeepsTheStartedRunAcrossReload() {
			doReturn(new ChallengeSettings()).when(managers).getListener(ChallengeSettings.KEY);
			core.ensureFacility(player, service);
			var ledger = FacilityLedger.get(server);
			assertTrue(service.beginShift(player, core.facility(), 50));
			assertTrue(ledger.schedule(core.facility(), core.link().unit(), 2400));
			when(level.getGameTime()).thenReturn(2400L);
			var border = mock(WorldBorder.class);
			when(level.getWorldBorder()).thenReturn(border);
			when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
			var challenges = new Challenges(Map.of());
			var started = new AtomicReference<UUID>();
			var participant = mock(Sweeper.class);
			var member = UUID.randomUUID();
			when(player.isAttackable()).thenReturn(true);
			when(player.attackable()).thenReturn(true);
			when(player.getMaxHealth()).thenReturn(20F);
			when(player.position()).thenReturn(Vec3.atCenterOf(core.getBlockPos()));
			when(level.getEntitiesOfClass(eq(LivingEntity.class), any(AABB.class))).thenReturn(List.of(player));
			when(level.getEntity(member)).thenReturn(participant);
			when(participant.getUUID()).thenReturn(member);
			when(participant.isAlive()).thenReturn(true);
			when(participant.challenge()).thenAnswer(call -> started.get());
			when(participant.bindTarget(player, Mode.ORDEAL)).thenReturn(true);
			when(participant.challengeTarget()).thenReturn(worker);
			try (var config = new ServerConfigScope(); var spawns = mockStatic(Sweeper.class)) {
				spawns.when(() -> Sweeper.spawn(eq(level), any(UUID.class), any(Challenges.Run.class), any(LivingEntity.class), eq(0))).thenAnswer(call -> {
					started.set(call.getArgument(1));
					return participant;
				});
				var enabled = config.setting("enable_meltdown_ordeals", false);
				var threshold = config.setting("ordeal_meltdown_threshold", 3);
				threshold.set(1);
				Challenges.ordeal(level, core, ledger);
				enabled.set(true);
				threshold.set(2);
				Challenges.ordeal(level, core, ledger);
				spawns.verifyNoInteractions();
				threshold.set(1);
				var storage = level.getDataStorage();
				doReturn(challenges, ledger).when(storage).computeIfAbsent(any());
				Challenges.ordeal(level, core, ledger);
				assertNotNull(started.get());
				assertFalse(ledger.eligible(worker, core.facility(), 1));
				var saved = Challenges.CODEC.encodeStart(NbtOps.INSTANCE, challenges).getOrThrow();
				enabled.set(false);
				threshold.set(9);
				var restored = Challenges.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow().run(started.get());
				assertTrue(restored.active(ledger, 2401));
				assertTrue(restored.rules().enabled());
				assertEquals(1, restored.rules().meltdownThreshold());
				assertFalse(ChallengeSettings.get(server, Mode.ORDEAL).enabled());
			}
		}

		@Test
		void instantToolUsesItsOwnDataPackAndNeverProducesWorkBoxes() {
			reload(8);
			var tools = ToolPrograms.current(server);
			var pack = pack("containment/tool_programs", COW, """
					{"mode":"INSTANT","duration_ticks":0,"heal":2,
					"research_stages":[{"id":"extra:observe","points":1}]}
					""");
			tools.apply(tools.prepare(pack, null), pack, null);
			assertTrue(service.program(COW).isEmpty());
			assertTrue(service.tool(COW).isPresent());
			click(choice(core, 0));
			assertTrue(service.beginShift(player, core.facility(), 4));
			click(choice(terminal, 0));
			click(choice(terminal, 0));
			verify(player).heal(2F);
			click(choice(terminal, 1));
			var progress = service.progress(player, core.facility(), COW).orElseThrow();
			assertTrue(progress.unlockedStages().contains(STAGE));
			assertEquals(0, progress.pendingEnergy());
			assertEquals(0, progress.researchPoints());
			assertTrue(WorkPrograms.current(server).queue.empty());
		}

		@Test
		void catalystsMatchTheToolRatingAndOnlySpendOnSuccessfulPlacement() {
			reload(8);
			var tools = ToolPrograms.current(server);
			var rule = new ToolProgram(ToolProgram.Mode.BORROWED, 2400, 0, Optional.empty(), List.of(), true,
					new WorkRisk(0, false, Map.of(WorkRisk.Channel.SPIRIT, 4F), 2));
			tools.apply(Map.of(COW, rule), null, null);
			core.ensureFacility(player, service);
			var intake = FacilityLedger.get(server).intake(worker, core.facility());
			var ticket = intake.issue(COW, -1);
			var egg = stack(FacilityBlocks.EGG.get(), 1);
			egg.set(FacilityBlocks.TOKEN.get(), ticket);
			var copy = egg.copy();
			when(player.getOffhandItem()).thenReturn(egg);
			var use = mock(UseOnContext.class);
			when(use.getLevel()).thenReturn(level);
			when(use.getClickedPos()).thenReturn(core.getBlockPos());
			when(use.getPlayer()).thenReturn(player);
			var wrong = stack(FacilityBlocks.HE.get(), 1);
			when(use.getItemInHand()).thenReturn(wrong);
			try (var placement = mockStatic(SpecimenIntake.class)) {
				assertEquals(InteractionResult.FAIL, FacilityBlocks.HE.get().useOn(use));
				placement.verifyNoInteractions();
			}
			assertEquals(1, wrong.getCount());
			var catalyst = stack(FacilityBlocks.TETH.get(), 2);
			when(use.getItemInHand()).thenReturn(catalyst);
			door(Direction.SOUTH, true);
			assertEquals(InteractionResult.FAIL, FacilityBlocks.TETH.get().useOn(use));
			assertEquals(ticket, intake.egg(ticket.specimen()));
			assertEquals(1, egg.getCount());
			assertEquals(2, catalyst.getCount());
			door(Direction.SOUTH, false);
			doReturn(List.of()).when(level).getEntitiesOfClass(eq(LivingEntity.class), any(), any());
			when(level.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
			when(level.noCollision(any(Entity.class))).thenReturn(true);
			when(level.addFreshEntity(any(Cow.class))).thenReturn(true);
			try (var spawned = mockConstruction(Cow.class, (cow, context) -> {
				doReturn(EntityType.COW).when(cow).getType();
				when(cow.isAlive()).thenReturn(true);
				when(cow.getUUID()).thenReturn(UUID.randomUUID());
				when(cow.getPersistentData()).thenReturn(new CompoundTag());
			})) {
				assertEquals(InteractionResult.SUCCESS, FacilityBlocks.TETH.get().useOn(use));
				assertTrue(egg.isEmpty());
				assertEquals(1, catalyst.getCount());
				assertNull(intake.egg(ticket.specimen()));
				assertEquals(ticket.specimen(), core.occupancy().specimen());
				var empty = place(FacilityBlocks.CORE.get(), new BlockPos(6, 1, 0));
				bind(empty);
				when(use.getClickedPos()).thenReturn(empty.getBlockPos());
				when(player.getOffhandItem()).thenReturn(copy);
				assertEquals(InteractionResult.FAIL, FacilityBlocks.TETH.get().useOn(use));
				assertEquals(1, spawned.constructed().size());
				assertEquals(1, copy.getCount());
				assertEquals(1, catalyst.getCount());
			}
		}

		@Test
		void timedToolRequiresRoomOrValidLoanAndNoRewardAfterExpiry() {
			reload(8);
			var tools = ToolPrograms.current(server);
			var data = pack("containment/tool_programs", COW, """
					{"mode":"CHANNELLED","duration_ticks":30,"heal":3}
					""");
			tools.apply(tools.prepare(data, null), data, null);
			click(choice(core, 0));
			assertTrue(service.beginShift(player, core.facility(), 4));
			assertFalse(tools.use(player, core, false));
			move(INSIDE);
			assertTrue(tools.use(player, core, false));
			assertFalse(tools.use(player, core, true));
			when(level.getGameTime()).thenReturn(10L);
			move(OUTSIDE);
			advance(1);
			assertFalse(tools.held(player, core));
			data = pack("containment/tool_programs", COW, """
					{"mode":"BORROWED","duration_ticks":30,"heal":3}
					""");
			tools.apply(tools.prepare(data, null), data, null);
			assertTrue(tools.use(player, core, false));
			var first = slots[0].copy();
			assertTrue(tools.validReceipt(player, first));
			when(level.getGameTime()).thenReturn(40L);
			advance(1);
			assertTrue(slots[0].isEmpty());
			assertFalse(tools.use(player, core, true));
			verify(player, never()).heal(anyFloat());
			assertTrue(tools.use(player, core, false));
			assertFalse(tools.validReceipt(player, first));
			when(level.getGameTime()).thenReturn(41L);
			assertTrue(tools.use(player, core, true));
			verify(player).heal(3F);
			assertEquals(1, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
		}

		@Test
		void channelledExitRetaliatesImmediatelyAndOnlyExpiryExhaustsTheHolder() {
			var tools = startTool("""
					{"mode":"CHANNELLED","duration_ticks":400,"effect":"lobecorp:you_must_be_happy",
					 "risk":{"retaliation":{"physics":6}}}
					""");
			move(OUTSIDE);
			when(level.getGameTime()).thenReturn(1L);
			tools.tick(server);
			tools.tick(server);
			verify(player).hurtServer(eq(level), any(), eq(6F));
			verify(player, never()).addEffect(any(MobEffectInstance.class));
			assertFalse(tools.held(player, core));
			move(INSIDE);
			assertTrue(tools.use(player, core, false));
			when(level.getGameTime()).thenReturn(400L);
			tools.tick(server);
			assertTrue(tools.held(player, core));
			when(level.getGameTime()).thenReturn(401L);
			assertFalse(tools.use(player, core, true));
			tools.tick(server);
			tools.tick(server);
			verify(player, times(2)).hurtServer(eq(level), any(), eq(6F));
			verify(player).addEffect(argThat(effect -> effect.getDuration() == 200 && effect.getEffect().value() ==
					BuiltInRegistries.MOB_EFFECT.getValue(Identifier.parse("lobecorp:happiness_exhaustion"))));
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
			assertTrue(tools.use(player, core, false));
			when(level.getGameTime()).thenReturn(402L);
			assertTrue(tools.use(player, core, true));
			assertFalse(tools.use(player, core, true));
			verify(player).addEffect(argThat(effect -> effect.getDuration() == 1200));
			verify(player, times(2)).hurtServer(eq(level), any(), anyFloat());
			assertEquals(1, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
		}

		@Test
		void borrowedAdjustmentExpiresOnceThroughTheSpiritChannel() {
			var tools = startTool("""
					{"mode":"BORROWED","duration_ticks":2400,"effect":"lobecorp:behavior_adjustment",
					 "risk":{"rating":2,"retaliation":{"spirit":4}}}
					""");
			doReturn(EntityType.PLAYER).when(player).getType();
			when(player.getAttribute(CombatAttributes.MAX_RATIONALITY)).thenReturn(mock(AttributeInstance.class));
			when(player.getAttributeValue(CombatAttributes.MAX_RATIONALITY)).thenReturn(20D);
			when(player.getAttributeValue(CombatAttributes.SPIRIT)).thenReturn(1D);
			var receipt = slots[0].copy();
			when(level.getGameTime()).thenReturn(2400L);
			tools.tick(server);
			ToolPrograms.depart(player);
			assertEquals(16F, player.getPersistentData().getFloatOr("containment:rationality", -1));
			assertTrue(slots[0].isEmpty());
			assertFalse(tools.validReceipt(player, receipt));
			verify(player).removeEffect(argThat(status -> status.value() ==
					BuiltInRegistries.MOB_EFFECT.getValue(Identifier.parse("lobecorp:behavior_adjustment"))));
			verify(player, never()).hurtServer(eq(level), any(), anyFloat());
		}

		@Test
		void notebookTimeoutRetiresBeforeDamageCanReenterDeparture() {
			var tools = startTool("""
					{"mode":"BORROWED","duration_ticks":2400,"effect":"lobecorp:research_notes",
					 "risk":{"rating":3,"retaliation":{"physics":8}}}
					""");
			doAnswer(call -> {
				assertFalse(tools.held(player, core));
				assertTrue(slots[0].isEmpty());
				ToolPrograms.depart(player);
				return true;
			}).when(player).hurtServer(eq(level), any(), eq(8F));
			when(level.getGameTime()).thenReturn(2400L);
			tools.tick(server);
			tools.tick(server);
			verify(player).hurtServer(eq(level), any(), eq(8F));
			verify(player.damageSources()).mobAttack(specimen);
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
		}

		@Test
		void sameEffectLoansAreIndependentAndStaleReceiptsCannotReplaceMissingOnes() {
			var identity = UUID.randomUUID();
			specimen.getPersistentData().store("containment:specimen", UUIDUtil.CODEC, identity);
			var tools = startTool("""
					{"mode":"BORROWED","duration_ticks":2400,"effect":"lobecorp:research_notes",
					 "risk":{"retaliation":{"physics":8}}}
					""");
			var first = slots[0].get(FacilityBlocks.RECEIPT.get());
			assertEquals(identity, first.specimen());
			var saved = new CompoundTag();
			saved.store("facility", UUIDUtil.CODEC, first.facility());
			saved.store("specimen", UUIDUtil.CODEC, first.specimen());
			saved.putLong("version", first.version());
			var old = BorrowedTool.Receipt.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
			assertTrue(old.loan().isEmpty());
			var stale = slots[0].copy();
			stale.set(FacilityBlocks.RECEIPT.get(), old);
			assertFalse(tools.validReceipt(player, stale));
			var room = FacilityRoom.scan(level, core);
			var other = place(FacilityBlocks.CORE.get(), new BlockPos(6, 1, 0));
			bind(other);
			var second = mock(LivingEntity.class);
			var entity = UUID.randomUUID();
			doReturn(EntityType.COW).when(second).getType();
			when(second.getUUID()).thenReturn(entity);
			when(second.isAlive()).thenReturn(true);
			when(second.getPersistentData()).thenReturn(new CompoundTag());
			when(second.blockPosition()).thenReturn(INSIDE);
			when(level.getEntity(entity)).thenReturn(second);
			assertTrue(other.assign(second, service, 0));
			when(inventory.getFreeSlot()).thenReturn(1);
			try (var rooms = mockStatic(FacilityRoom.class)) {
				rooms.when(() -> FacilityRoom.scan(level, other)).thenReturn(room);
				rooms.when(() -> FacilityRoom.scan(level, core)).thenReturn(room);
				assertTrue(tools.use(player, other, false));
				assertTrue(tools.held(player, core));
				assertTrue(tools.held(player, other));
				slots[2] = slots[0].copy();
				when(level.getGameTime()).thenReturn(1L);
				assertTrue(tools.use(player, core, true));
				assertTrue(slots[0].isEmpty());
				assertTrue(slots[2].isEmpty());
				assertTrue(tools.validReceipt(player, slots[1]));
				verify(player, never()).removeEffect(any());
				slots[1] = stale;
				tools.tick(server);
				assertFalse(tools.held(player, other));
				verify(player).removeEffect(any());
				verify(player).hurtServer(eq(level), any(), eq(8F));
				assertEquals(1, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
			}
		}

		@Test
		void missingSubjectStillRetiresTheOriginalRiskWithoutAwardingObservation() {
			var tools = startTool("""
					{"mode":"BORROWED","duration_ticks":100,"heal":3,"risk":{"retaliation":{"physics":5}}}
					""");
			var id = specimen.getUUID();
			when(level.getEntity(id)).thenReturn(null);
			tools.tick(server);
			tools.tick(server);
			assertTrue(slots[0].isEmpty());
			verify(player.damageSources()).generic();
			verify(player).hurtServer(eq(level), any(), eq(5F));
			verify(player, never()).heal(anyFloat());
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
		}

		@Test
		void removingTheToolDefinitionCleansTheReceiptAndEffectWithoutApplyingObsoleteDamage() {
			var previous = startTool("""
					{"mode":"BORROWED","duration_ticks":100,"effect":"lobecorp:research_notes",
					 "risk":{"retaliation":{"physics":5}}}
					""");
			reload(8);
			ToolPrograms.current(server).tick(server);
			assertFalse(previous.held(player, core));
			assertTrue(slots[0].isEmpty());
			verify(player).removeEffect(any());
			verify(player, never()).hurtServer(eq(level), any(), anyFloat());
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().researchPoints());
		}

		private ToolPrograms startTool(String json) {
			reload(8);
			var tools = ToolPrograms.current(server);
			var data = pack("containment/tool_programs", COW, json);
			tools.apply(tools.prepare(data, null), data, null);
			click(choice(core, 0));
			assertTrue(service.beginShift(player, core.facility(), 4));
			move(INSIDE);
			when(player.damageSources()).thenReturn(mock(DamageSources.class, RETURNS_MOCKS));
			when(player.getAttributeValue(CombatAttributes.PHYSICAL)).thenReturn(1D);
			assertTrue(tools.use(player, core, false));
			return tools;
		}

		@Test
		void conductorClickRechecksDutyAndConsumesTheServerTicketOnce() {
			var employee = mock(Employee.class);
			var id = UUID.randomUUID();
			when(employee.level()).thenReturn(level);
			when(employee.getUUID()).thenReturn(id);
			when(employee.isAlive()).thenReturn(true);
			when(employee.supervisedBy(worker)).thenReturn(true);
			when(employee.getName()).thenReturn(StationDialogs.text("join"));
			when(employee.getBoundingBox()).thenReturn(new AABB(INSIDE));
			when(level.getEntity(id)).thenReturn(employee);
			when(player.getEyePosition()).thenReturn(OUTSIDE.getCenter());
			when(player.getBoundingBox()).thenReturn(new AABB(OUTSIDE));
			when(player.hasLineOfSight(employee)).thenReturn(true);
			when(player.pick(32, 1, false)).thenReturn(BlockHitResult.miss(INSIDE.south(5).getCenter(), Direction.NORTH, INSIDE));
			when(level.getEntitiesOfClass(eq(Mob.class), any(), any())).thenReturn(List.of(employee)).thenReturn(List.of())
					.thenReturn(List.of(employee)).thenReturn(List.of());
			var data = mock(ConductorData.class);
			when(data.join(eq(employee), anyString())).thenReturn(true);
			try (var resolver = mockStatic(ConductorData.class)) {
				resolver.when(() -> ConductorData.get(server)).thenReturn(data);
				var controller = WorkPrograms.current(server).conductor;
				controller.open(player);
				var stale = ((CustomAll) panel.actions().getFirst().action().orElseThrow()).additions().orElseThrow();
				when(employee.onDuty()).thenReturn(true);
				assertFalse(controller.submit(player, stale));
				when(employee.onDuty()).thenReturn(false);
				assertFalse(controller.submit(player, stale));
				controller.open(player);
				var ticket = ((CustomAll) panel.actions().getFirst().action().orElseThrow()).additions().orElseThrow();
				assertTrue(controller.submit(player, ticket));
				assertFalse(controller.submit(player, ticket));
				verify(data).join(employee, "supervisor/" + worker);
			}
		}

		@Test
		void workCueGrantsExactlyOneGuardAfterServerValidation() {
			var programs = new WorkPrograms();
			var data = pack("containment/work_programs", COW, """
					{"boxes":4,"preferences":{"lobecorp:instinct":0.4}}
					""");
			programs.apply(programs.prepare(data, null), data, null);
			doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
			var random = mock(RandomSource.class);
			when(random.nextDouble()).thenReturn(0.5);
			when(player.getRandom()).thenReturn(random);
			when(player.getEyePosition()).thenReturn(Vec3.ZERO);
			when(player.getViewVector(1)).thenReturn(new Vec3(0, 0, 1));
			when(specimen.getEyePosition()).thenReturn(new Vec3(0, 0, 2));
			when(level.clip(any())).thenReturn(BlockHitResult.miss(Vec3.ZERO, Direction.UP, INSIDE));
			var sent = new AtomicReference<WorkCue>();
			try (var packets = mockStatic(PacketDistributor.class, call -> {
				if (call.getArgument(1) instanceof WorkCue cue) sent.set(cue);
				return null;
			})) {
				reserve();
				move(INSIDE);
				advance(50);
				var cue = sent.get();
				assertNotNull(cue);
				assertFalse(programs.queue.respond(player, new WorkCue(cue.unit(), UUID.randomUUID(), cue.work(), cue.focus())));
				when(player.distanceToSqr(specimen)).thenReturn(100D);
				assertFalse(programs.queue.respond(player, cue));
				when(player.distanceToSqr(specimen)).thenReturn(4D);
				assertTrue(programs.queue.respond(player, cue));
				assertFalse(programs.queue.respond(player, cue));
				advance(230);
				assertEquals(1, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
				assertFalse(programs.queue.respond(player, sent.get()));
			}
		}

		@Test
		void failedWorkPersistsCounterAcrossReleaseAndOpensTheGateAtZero() {
			var programs = new WorkPrograms();
			var data = pack("containment/work_programs", COW, """
					{"boxes":1,"preferences":{"extra:study":0},"risk":{"counter":2,"escapable":true,
					"retaliation":{"spirit":3}}}
					""");
			programs.apply(programs.prepare(data, null), data, null);
			doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
			var resources = new CompoundTag();
			when(player.getPersistentData()).thenReturn(resources);
			when(specimen.getPersistentData()).thenReturn(new CompoundTag());
			when(specimen.position()).thenReturn(Vec3.atCenterOf(INSIDE));
			when(player.getAttributeValue(CombatAttributes.SPIRIT)).thenReturn(1D);
			doReturn(EntityType.PLAYER).when(player).getType();
			when(player.getAttribute(CombatAttributes.MAX_RATIONALITY)).thenReturn(mock(AttributeInstance.class));
			when(player.getAttributeValue(CombatAttributes.MAX_RATIONALITY)).thenReturn(20D);
			reserve();
			move(INSIDE);
			advance(280);
			assertEquals(17F, resources.getFloatOr("containment:rationality", -1));
			assertEquals(1, core.counter());
			assertTrue(core.release(player, service));
			assertTrue(core.register(level, service));
			assertEquals(1, core.counter());
			click(choice(terminal, 0));
			advance(280);
			assertNull(core.claim());
			verify(level).scheduleTick(DOOR, FacilityBlocks.DOOR.get(), 100);
		}

		@Test
		void failedWorkUsesTheSpecimenOutputAndTheWorkersDefenseBeforeLosingMind() {
			var programs = new WorkPrograms();
			var data = pack("containment/work_programs", COW, """
					{"boxes":1,"preferences":{"extra:study":0},"risk":{"retaliation":{"spirit":10}}}
					""");
			programs.apply(programs.prepare(data, null), data, null);
			doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
			var state = new CompoundTag();
			state.putString("panic_type", "lobecorp:atrophied");
			when(specimen.getExistingDataOrNull(CombatAttachments.BREAK)).thenReturn(state);
			when(specimen.getExistingDataOrNull(CombatAttachments.RESOURCES)).thenReturn(new CombatAttachments.Balances(-1, 20, 20, 20));
			when(specimen.getAttribute(CombatAttributes.MAX_RATIONALITY)).thenReturn(mock(AttributeInstance.class));
			when(specimen.getAttributeValue(CombatAttributes.MAX_RATIONALITY)).thenReturn(20D);
			var taken = new AttributeInstance(CombatAttributes.DAMAGE_TAKEN, ignored -> {});
			taken.setBaseValue(0.5);
			doReturn(EntityType.PLAYER).when(player).getType();
			when(player.getAttribute(CombatAttributes.DAMAGE_TAKEN)).thenReturn(taken);
			when(player.getAttribute(CombatAttributes.MAX_RATIONALITY)).thenReturn(mock(AttributeInstance.class));
			when(player.getAttributeValue(CombatAttributes.MAX_RATIONALITY)).thenReturn(20D);
			when(player.getAttributeValue(CombatAttributes.SPIRIT)).thenReturn(2D);
			when(player.getAttributeValue(CombatAttributes.SPIRIT_DEFENSE)).thenReturn(1D);
			reserve();
			move(INSIDE);
			advance(280);
			assertEquals(13, player.getPersistentData().getFloatOr("containment:rationality", -1));
			verify(player, never()).hurtServer(eq(level), any(), anyFloat());
		}

		@Test
		void fatalRetaliationCancelsBeforeTheLastBoxCanSettle() {
			var programs = new WorkPrograms();
			var data = pack("containment/work_programs", COW, """
					{"boxes":2,"preferences":{"extra:study":0.5},"risk":{"retaliation":{"physics":5}}}
					""");
			programs.apply(programs.prepare(data, null), data, null);
			doReturn(programs).when(managers).getListener(WorkPrograms.KEY);
			var random = mock(RandomSource.class);
			when(random.nextDouble()).thenReturn(0.1, 0.9);
			when(player.getRandom()).thenReturn(random);
			when(player.damageSources()).thenReturn(mock(DamageSources.class));
			when(player.getAttributeValue(CombatAttributes.PHYSICAL)).thenReturn(1D);
			doAnswer(call -> {
				doReturn(false).when(player).isAlive();
				return true;
			}).when(player).hurtServer(eq(level), any(), eq(5F));
			reserve();
			move(INSIDE);
			advance(280);
			assertFalse(player.isAlive());
			when(player.isAlive()).thenReturn(true);
			assertTrue(programs.queue.empty());
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
		}

		private DoorAccess bindDoor(BlockPos position) {
			var access = new DoorAccess(position, blocks.get(position));
			access.setLevel(level);
			doReturn(access).when(level).getBlockEntity(position);
			var linker = stack(FacilityBlocks.LINKER.get(), 1);
			core.link(player, linker);
			assertTrue(access.select(player, linker));
			return access;
		}

		private void stand(Employee employee, BlockPos feet) {
			var point = Vec3.atBottomCenterOf(feet);
			when(employee.position()).thenReturn(point);
			when(employee.blockPosition()).thenReturn(feet);
			when(employee.getBoundingBox()).thenReturn(new AABB(point, point.add(0, 1.8, 0)).inflate(0.3, 0, 0.3));
		}

		private Employee staff(BlockPos feet) {
			click(choice(core, 0));
			assertTrue(service.beginShift(player, core.facility(), 12));
			var border = mock(WorldBorder.class);
			when(level.getWorldBorder()).thenReturn(border);
			when(border.isWithinBounds(any(AABB.class))).thenReturn(true);
			var employee = mock(Employee.class);
			var id = UUID.randomUUID();
			when(level.getEntity(id)).thenReturn(employee);
			when(employee.level()).thenReturn(level);
			when(employee.isAlive()).thenReturn(true);
			when(employee.onGround()).thenReturn(true);
			when(employee.getName()).thenReturn(Component.literal("Staff"));
			when(employee.getUUID()).thenReturn(id);
			when(employee.getRandom()).thenReturn(RandomSource.create(1));
			when(employee.getMoveControl()).thenReturn(mock(MoveControl.class));
			when(employee.getNavigation()).thenReturn(mock(PathNavigation.class));
			when(employee.available(player, terminal.getBlockPos(), core.facility())).thenCallRealMethod();
			when(employee.canWork(worker, core.facility())).thenCallRealMethod();
			when(employee.onDuty()).thenCallRealMethod();
			when(employee.route()).thenCallRealMethod();
			doCallRealMethod().when(employee).travel(any(EmployeeRoute.class));
			when(level.noCollision(eq(employee), any(AABB.class))).thenReturn(true);
			when(level.getEntitiesOfClass(eq(Employee.class), any(), any())).thenAnswer(call -> {
				Predicate<Employee> filter = call.getArgument(2);
				return filter.test(employee) ? List.of(employee) : List.of();
			});
			doAnswer(call -> {
				AABB bounds = call.getArgument(1);
				Predicate<LivingEntity> filter = call.getArgument(2);
				return bounds.intersects(new AABB(specimen.blockPosition())) && filter.test(specimen) ? List.of(specimen) : List.of();
			}).when(level).getEntitiesOfClass(eq(LivingEntity.class), any(), any());
			stand(employee, feet);
			return employee;
		}

		@Test
		void employeeDispatchChecksOwnershipAndUsesTheSameShift() {
			assertSame(Employees.TYPE.get(), BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse("lobecorp:facility_employee")));
			var employee = staff(OUTSIDE);
			var station = terminal.getBlockPos();
			var id = employee.getUUID();
			var job = new Assignment(core.facility(), core.link().unit(), core.version(), COW, TYPE);
			assertFalse(Employees.assign(player, station, id, service, core, job));
			when(employee.serves(worker, core.facility())).thenReturn(true);
			assertFalse(Employees.assign(player, station, id, service, core, job));
			assertFalse(employee.onDuty());
			bindDoor(DOOR);
			click(choice(terminal, 1));
			var route = employee.route();
			assertNotNull(route);
			assertEquals(DOOR, route.current().door());
			assertEquals(core.getBlockPos().south(), route.work());
			assertFalse(Employees.assign(player, station, id, service, core, job));
			stand(employee, route.work());
			advance(80);
			assertTrue(service.status(player, core.facility(), job.unit()).orElseThrow().paused());
			stand(employee, OUTSIDE);
			door(Direction.SOUTH, true);
			assertTrue(route.tick(level, employee, worker, true));
			verify(employee.getMoveControl()).setWantedPosition(3.5, 1, 1.5, 1);
			stand(employee, INSIDE);
			door(Direction.SOUTH, false);
			assertTrue(route.tick(level, employee, worker, true));
			assertEquals(1, route.crossed());
			advance(80);
			stand(employee, route.work());
			door(Direction.SOUTH, true);
			advance(80);
			var paused = service.status(player, core.facility(), job.unit()).orElseThrow();
			assertTrue(paused.paused());
			assertEquals(0, paused.positive() + paused.negative());
			door(Direction.SOUTH, false);
			advance(280);
			assertEquals(12, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
			assertFalse(WorkPrograms.current(server).queue.busy(id));
			assertTrue(employee.onDuty());
			stand(employee, INSIDE);
			door(Direction.SOUTH, true);
			assertTrue(route.tick(level, employee, worker, false));
			assertTrue(route.exiting());
			stand(employee, OUTSIDE);
			assertFalse(route.tick(level, employee, worker, false));
		}

		@Test
		void dispatchSkipsUnboundEntranceAndRejectsBlockedLandingsOrAReplacedController() {
			var farther = new BlockPos(6, 1, 1);
			door(farther, Direction.WEST, false);
			blocks.put(farther.east(), Blocks.AIR.defaultBlockState());
			blocks.put(farther.east().above(), Blocks.AIR.defaultBlockState());
			var employee = staff(OUTSIDE);
			when(employee.serves(worker, core.facility())).thenReturn(true);
			var unbound = new DoorAccess(DOOR, blocks.get(DOOR));
			unbound.setLevel(level);
			doReturn(unbound).when(level).getBlockEntity(DOOR);
			bindDoor(farther);
			var path = mock(Path.class);
			when(employee.getNavigation().createPath(farther.east(), 0, Employees.RANGE)).thenReturn(path);
			click(choice(terminal, 1));
			assertFalse(employee.onDuty());
			when(path.canReach()).thenReturn(true);
			when(path.getNodeCount()).thenReturn(1);
			when(path.getEntityPosAtNode(employee, 0)).thenReturn(Vec3.atBottomCenterOf(farther.east()));
			when(level.noCollision(eq(employee), any(AABB.class))).thenAnswer(call -> {
				AABB bounds = call.getArgument(1);
				return !bounds.intersects(new AABB(farther.west().above()));
			});
			click(choice(terminal, 1));
			assertFalse(employee.onDuty());
			doReturn(true).when(level).noCollision(eq(employee), any(AABB.class));
			when(specimen.blockPosition()).thenReturn(core.getBlockPos().south());
			click(choice(terminal, 1));
			var route = employee.route();
			assertEquals(farther, route.current().door());
			assertNotEquals(specimen.blockPosition(), route.work());
			bindDoor(farther);
			advance(1);
			assertTrue(WorkPrograms.current(server).queue.empty());
			assertFalse(route.tick(level, employee, worker, false));
			assertEquals(0, route.crossed());
		}

		@Test
		void pairedDispatchKeepsTheReturnInterlockAcrossCancellationUnlinkAndReload() {
			var outer = DOOR.north(3);
			for (var feet : List.of(outer.north(), outer.south())) {
				blocks.put(feet, Blocks.AIR.defaultBlockState());
				blocks.put(feet.above(), Blocks.AIR.defaultBlockState());
			}
			door(outer, Direction.NORTH, false);
			var employee = staff(outer.north());
			when(employee.serves(worker, core.facility())).thenReturn(true);
			var innerAccess = bindDoor(DOOR);
			var outerAccess = bindDoor(outer);
			var linker = stack(FacilityBlocks.LINKER.get(), 1);
			assertTrue(innerAccess.select(player, linker));
			assertTrue(outerAccess.select(player, linker));
			when(level.isLoaded(outer)).thenReturn(false);
			clearInvocations(level);
			click(choice(terminal, 1));
			assertFalse(employee.onDuty());
			verify(level, never()).getBlockEntity(outer);
			when(level.isLoaded(outer)).thenReturn(true);
			click(choice(terminal, 1));
			var route = employee.route();
			assertNotNull(route);
			assertEquals(outer, route.current().door());
			assertEquals(outer.north(), route.current().from());
			door(outer, Direction.NORTH, true);
			assertTrue(route.tick(level, employee, worker, true));
			stand(employee, outer.south());
			assertTrue(route.tick(level, employee, worker, true));
			assertEquals(DOOR, route.current().door());
			stand(employee, OUTSIDE);
			assertFalse(route.partnerClosed(level, DOOR));
			assertTrue(route.tick(level, employee, worker, true));
			verify(employee.getMoveControl(), never()).setWantedPosition(3.5, 1, 1.5, 1);
			door(outer, Direction.NORTH, false);
			assertTrue(route.partnerClosed(level, DOOR));
			var saved = EmployeeRoute.CODEC.encodeStart(NbtOps.INSTANCE, route).getOrThrow();
			var restored = EmployeeRoute.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
			stand(employee, DOOR);
			restored.restore(employee, route.crossed(), false);
			assertTrue(restored.exiting());
			assertEquals(2, restored.crossed());
			assertEquals(DOOR, restored.current().door());
			assertFalse(WorkPrograms.current(server).queue.assigned(employee.getUUID(), restored));
			stand(employee, OUTSIDE);
			assertTrue(service.cancel(player, core.facility(), core.link().unit()));
			assertTrue(route.tick(level, employee, worker, false));
			assertEquals(outer, route.current().door());
			var next = mock(Employee.class);
			stand(next, outer.north());
			assertNull(EmployeePaths.plan(level, core, FacilityRoom.scan(level, core), next));
			doReturn(null).when(level).getBlockEntity(DOOR);
			blocks.put(DOOR, Blocks.AIR.defaultBlockState());
			blocks.put(DOOR.above(), Blocks.AIR.defaultBlockState());
			assertFalse(outerAccess.canOpen(level));
			assertTrue(outerAccess.canOpen(level, route));
			doReturn(innerAccess).when(level).getBlockEntity(DOOR);
			door(Direction.SOUTH, false);
			assertTrue(innerAccess.select(player, linker));
			assertTrue(innerAccess.select(player, linker));
			door(Direction.SOUTH, true);
			assertFalse(outerAccess.canOpen(level));
			door(Direction.SOUTH, false);
			assertTrue(outerAccess.canOpen(level));
			stand(employee, outer.south());
			door(outer, Direction.NORTH, true);
			assertTrue(route.tick(level, employee, worker, false));
			stand(employee, outer.north());
			assertFalse(route.tick(level, employee, worker, false));
			assertEquals(0, route.crossed());
		}

		@Test
		void consoleTrainingConsumesOnlySettledEnergyAndRejectsReplayAndStalePrices() {
			var attribute = new AttributeInstance(CombatAttributes.FORTITUDE, ignored -> {});
			attribute.setBaseValue(24);
			when(player.getAttribute(CombatAttributes.FORTITUDE)).thenReturn(attribute);
			choice(console, 0);
			var ledger = FacilityLedger.get(server);
			var facility = core.facility();
			assertTrue(ledger.begin(worker, facility, 8));
			assertTrue(ledger.convert(worker, facility, 8));
			choice(console, 0);
			click(choice(console, panel.actions().size() - 1));
			assertEquals(24, attribute.getBaseValue());
			assertTrue(ledger.settle(worker, facility));
			choice(console, 0);
			int training = panel.actions().size() - 1;
			var stale = choice(console, training);
			attribute.setBaseValue(25);
			click(stale);
			assertEquals(25, attribute.getBaseValue());
			var accepted = choice(console, training);
			click(accepted);
			click(accepted);
			assertEquals(26, attribute.getBaseValue());
			assertEquals(6, service.progress(player, facility, COW).orElseThrow().settledEnergy());
			attribute.setBaseValue(110.75);
			click(choice(console, training));
			assertEquals(111, attribute.getBaseValue());
			assertEquals(1, service.progress(player, facility, COW).orElseThrow().settledEnergy());
			choice(console, 0);
			assertEquals(training, panel.actions().size());
		}

		@Test
		void recruitmentRequiresEightEmeraldsAndNeverConsumesAnIncompleteFee() {
			slots[1] = stack(Items.EMERALD, 3);
			slots[3] = stack(Items.EMERALD, 4);
			click(choice(console, 1));
			assertTrue(Employees.fee(inventory, 8).isEmpty());
			verify(inventory, never()).removeItem(anyInt(), anyInt());
			slots[4] = stack(Items.EMERALD, 9);
			assertEquals(Map.of(1, 3, 3, 4, 4, 1), Employees.fee(inventory, 8));
		}

		@Test
		void actualButtonsReserveWaitForEntrySettleResearchAndManufactureOnce() {
			reserve();
			advance(12);
			move(INSIDE);
			advance(140);
			door(Direction.SOUTH, true);
			advance(14);
			var work = service.status(player, core.facility(), core.link().unit()).orElseThrow();
			assertTrue(work.paused());
			assertEquals(2, work.positive());
			door(Direction.SOUTH, false);
			advance(139);
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
			advance(1);
			move(OUTSIDE);
			assertEquals(12, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
			click(choice(console, 0));
			click(choice(terminal, 0));
			slots[0] = stack(Items.IRON_INGOT, 3);
			var buy = choice(bench, 0);
			click(buy);
			click(buy);
			assertTrue(slots[0].is(Items.DIAMOND));
			assertEquals(4, service.progress(player, core.facility(), COW).orElseThrow().settledEnergy());
		}

		@Test
		void oldRoomGetsItsSpeciesOnLoadAndAStaleFreeToolUnlockCannotFollowRelease() {
			reload(8);
			var tools = ToolPrograms.current(server);
			var data = pack("containment/tool_programs", COW, """
					{"mode":"INSTANT","duration_ticks":0,"heal":2,
					 "research_stages":[{"id":"extra:observe","points":0}]}
					""");
			tools.apply(tools.prepare(data, null), data, null);
			var second = place(FacilityBlocks.CORE.get(), new BlockPos(7, 1, 0));
			bind(second);
			assertTrue(second.assign(specimen, service, 0));
			var ledger = FacilityLedger.get(server);
			var facility = core.facility();
			var room = ledger.occupancy(facility, second.link().unit());
			ledger.occupy(facility, new RoomOccupancy(room.core(), room.specimen(), room.entity(), room.revision(), false));
			assertTrue(ledger.researchSpecies(worker, facility).isEmpty());
			second.onLoad();
			assertEquals(List.of(COW), ledger.researchSpecies(worker, facility));
			choice(console, 0);
			var stale = choice(console, panel.actions().size() - 1);
			assertTrue(second.release(player, service));
			click(stale);
			assertTrue(ledger.researchSpecies(worker, facility).isEmpty());
			assertTrue(ledger.archives(worker, facility).isEmpty());
			assertTrue(second.assign(specimen, service, 0));
			choice(console, 0);
			click(choice(console, panel.actions().size() - 1));
			assertTrue(ledger.archives(worker, facility).contains(STAGE));
		}

		@Test
		void consoleUnlocksArmorAcrossRoomsAndBenchRetainsTheBlueprintAfterSealing() {
			boolean catalog = ModList.get().isLoaded("ego_abnormalities");
			boolean equipment = catalog && ModList.get().isLoaded("ego_equipment");
			var queen = Identifier.parse(catalog ? "lobecorp:the_queen_of_hatred" : "minecraft:pig");
			var teddy = catalog ? Identifier.parse("lobecorp:happy_teddy_bear") : COW;
			var suit = Identifier.parse(equipment ? "lobecorp:bear_paws_suit" : "minecraft:iron_chestplate");
			var management = teddy.withSuffix("/management");
			if (!catalog) {
				var stages = List.of(new WorkProgram.Stage(teddy.withSuffix("/identity"), 15, List.of()),
						new WorkProgram.Stage(teddy.withSuffix("/preferences"), 8, List.of()),
						new WorkProgram.Stage(management, 15, List.of(suit)));
				WorkPrograms.current(server).apply(Map.of(queen, service.program(COW).orElseThrow(),
						teddy, new WorkProgram(15, Map.of(TYPE, 1D), stages, 1, 1, true)), null, null);
			}
			if (!equipment) {
				var copper = new ResearchBlueprint.Material(Identifier.parse("minecraft:copper_ingot"), 12);
				var recipe = new ResearchBlueprint(teddy, suit, 48, List.of(copper), Optional.of(management), true);
				var blueprints = new Blueprints(ITEMS);
				blueprints.apply(Map.of(suit, recipe), null, null);
				doReturn(blueprints).when(managers).getListener(Blueprints.KEY);
			}

			var teddyRoom = core;
			var anchor = place(FacilityBlocks.CORE.get(), new BlockPos(7, 1, 0));
			bind(anchor);
			core = anchor;
			bind(console);
			bind(bench);
			assertSame(anchor, console.core(player));
			assertSame(anchor, bench.core(player));
			var other = mock(LivingEntity.class);
			when(other.getUUID()).thenReturn(UUID.randomUUID());
			when(other.isAlive()).thenReturn(true);
			when(other.getPersistentData()).thenReturn(new CompoundTag());
			doReturn(BuiltInRegistries.ENTITY_TYPE.getOptional(queen).orElseThrow()).when(other).getType();
			doReturn(BuiltInRegistries.ENTITY_TYPE.getOptional(teddy).orElseThrow()).when(specimen).getType();
			assertTrue(anchor.assign(other, service, 0));
			assertTrue(teddyRoom.assign(specimen, service, 0));
			var ledger = FacilityLedger.get(server);
			var facility = anchor.facility();
			assertEquals(List.of(teddy, queen), ledger.researchSpecies(worker, facility));
			assertTrue(ledger.begin(worker, facility, 47));
			var program = service.program(teddy).orElseThrow();
			for (int round = 0; round < 3; round++) assertTrue(ledger.award(worker, facility, teddy, program, 15));
			assertTrue(ledger.convert(worker, facility, 2));
			assertTrue(ledger.settle(worker, facility));
			for (var stage : program.stages().subList(0, 3)) {
				choice(console, 0);
				var unlock = choice(console, panel.actions().size() - 2);
				click(unlock);
				click(unlock);
				assertTrue(service.progress(player, facility, teddy).orElseThrow().unlockedStages().contains(stage.id()));
			}
			assertEquals(7, service.progress(player, facility, teddy).orElseThrow().researchPoints());
			assertTrue(service.progress(player, facility, queen).orElseThrow().unlockedStages().isEmpty());
			var quote = service.available(player, facility, teddy).get(suit);
			assertNotNull(quote);
			slots[0] = stack(Items.COPPER_INGOT, 12);
			click(choice(bench, 0));
			assertEquals(47, service.progress(player, facility, teddy).orElseThrow().settledEnergy());
			assertTrue(slots[0].is(Items.COPPER_INGOT));
			assertEquals(12, slots[0].getCount());
			verify(inventory, never()).removeItem(anyInt(), anyInt());

			var separate = ledger.create(worker);
			assertTrue(ledger.begin(worker, separate, 48));
			assertTrue(ledger.convert(worker, separate, 48));
			assertTrue(ledger.settle(worker, separate));
			assertTrue(service.available(player, separate, teddy).isEmpty());
			assertFalse(service.manufacture(player, separate, suit, quote));
			assertTrue(ledger.begin(worker, facility, 1));
			assertTrue(ledger.convert(worker, facility, 1));
			assertTrue(ledger.settle(worker, facility));
			var buy = choice(bench, 0);
			click(buy);
			click(buy);
			verify(inventory).removeItem(0, 12);
			assertEquals(suit, BuiltInRegistries.ITEM.getKey(slots[0].getItem()));
			assertEquals(1, slots[0].getCount());
			assertEquals(0, service.progress(player, facility, teddy).orElseThrow().settledEnergy());
			assertEquals(48, service.progress(player, separate, teddy).orElseThrow().settledEnergy());

			doReturn(RegistryAccess.EMPTY).when(level).registryAccess();
			doReturn(List.of(level)).when(server).getAllLevels();
			when(inventory.getFreeSlot()).thenReturn(4);
			assertTrue(SpecimenIntake.seal(player, teddyRoom));
			assertNull(teddyRoom.claim());
			assertEquals(quote, service.available(player, facility, teddy).get(suit));
			assertTrue(anchor.release(player, service));
			choice(bench, 0);
			assertEquals(1, panel.actions().size());
		}

		@Test
		void cachedRoomIsRecheckedOnLastTickAndNeverCreditsABreachedWall() {
			reserve();
			move(INSIDE);
			advance(2);
			door(Direction.SOUTH, true);
			advance(1);
			door(Direction.SOUTH, false);
			advance(277);
			var wall = new BlockPos(3, 1, 6);
			verify(level, atMost(35)).getBlockState(wall);
			for (int depth = 6; depth <= 20; depth++) blocks.put(new BlockPos(3, 1, depth), Blocks.AIR.defaultBlockState());
			advance(1);
			assertTrue(service.status(player, core.facility(), core.link().unit()).isEmpty());
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
		}

		@Test
		void emergencyButtonReadsCurrentPenaltyOnceAndNeverOverdrawsSettledEnergy() {
			assertEquals(0, ContainmentConfig.emergencySettledEnergyPenalty());
			choice(console, 0);
			var ledger = FacilityLedger.get(server);
			var facility = core.facility();
			assertTrue(service.beginShift(player, facility, 12));
			assertTrue(ledger.convert(worker, facility, 12));
			assertTrue(service.settleShift(player, facility));
			withSetting("emergency_settled_energy_penalty", 0, penalty -> {
				assertFalse(penalty.getSpec().test(-1));
				assertTrue(penalty.getSpec().test(Integer.MAX_VALUE));
				assertTrue(service.beginShift(player, facility, 24));
				var free = choice(console, 0);
				free.putString("target", "STOP");
				click(free);
				assertEquals(12, service.progress(player, facility, COW).orElseThrow().settledEnergy());

				assertTrue(service.beginShift(player, facility, 24));
				assertTrue(ledger.convert(worker, facility, 3));
				assertTrue(ledger.observe(worker, facility, COW));
				var stop = choice(console, 0);
				stop.putString("target", "STOP");
				penalty.set(5);
				click(stop);
				click(stop);
				assertFalse(service.terminateShift(player, facility, 5));
				var state = service.progress(player, facility, COW).orElseThrow();
				assertFalse(state.active());
				assertEquals(0, state.pendingEnergy());
				assertEquals(7, state.settledEnergy());
				assertEquals(1, state.researchPoints());

				assertTrue(service.beginShift(player, facility, 24));
				penalty.set(Integer.MAX_VALUE);
				var last = choice(console, 0);
				last.putString("target", "STOP");
				click(last);
				assertEquals(0, service.progress(player, facility, COW).orElseThrow().settledEnergy());
			});
		}

		@Test
		void invalidTargetExpiredDialogAndStaleTerminationCannotChangeShift() {
			var invalid = choice(console, 0);
			invalid.putString("target", "-100");
			click(invalid);
			var expired = choice(console, 0);
			expired.putString("target", "99");
			when(server.getTickCount()).thenReturn(600);
			click(expired);
			assertTrue(service.beginShift(player, core.facility(), 99));
			var stop = choice(console, 0);
			stop.putString("target", "STOP");
			assertTrue(service.terminateShift(player, core.facility(), 0));
			assertTrue(service.beginShift(player, core.facility(), 99));
			click(stop);
			assertTrue(service.progress(player, core.facility(), COW).orElseThrow().active());
		}

		@Test
		void waitingExpiresAndDeadSpecimenCancelsWithoutCredit() {
			reserve();
			advance(601);
			assertTrue(service.status(player, core.facility(), core.link().unit()).isEmpty());
			click(choice(terminal, 0));
			move(INSIDE);
			advance(141);
			when(specimen.isAlive()).thenReturn(false);
			advance(1);
			assertTrue(service.status(player, core.facility(), core.link().unit()).isEmpty());
			assertEquals(0, service.progress(player, core.facility(), COW).orElseThrow().pendingEnergy());
		}

		@Test
		void positionOnlyLegacyLinksDecodeButDoNotGrantAccess() {
			var position = core.link().position();
			var encoded = GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, position).getOrThrow();
			var tagged = new CompoundTag();
			tagged.put("position", encoded);
			tagged.putBoolean("door", false);
			for (var legacy : List.of(encoded, tagged)) {
				var link = StationNode.Link.CODEC.parse(NbtOps.INSTANCE, legacy).getOrThrow();
				assertEquals(position, link.position());
				assertNull(link.resolve(level, worker));
			}
			assertSame(core, core.link().resolve(level, worker));
		}

		@Test
		void fullFacilityRefusesRegistrationBeforeReleasingTheWildClaim() {
			core.ensureFacility(player, service);
			var ledger = FacilityLedger.get(server);
			for (int index = 0; index < ContainmentConfig.facilityCapacity(); index++) {
				var link = new StationNode.Link(GlobalPos.of(Level.OVERWORLD, new BlockPos(index, 100, 0)), UUID.randomUUID());
				ledger.occupy(core.facility(), new RoomOccupancy(link, UUID.randomUUID(), UUID.randomUUID(), 1, false));
			}
			var wild = WildClaims.get(server);
			var identity = UUID.randomUUID();
			var claim = new WildClaims.Claim(core.facility(), COW, specimen.getUUID(), 1, false, 0, Optional.empty(), Optional.empty());
			assertTrue(wild.insert(identity, claim));
			long revision = core.version();
			click(choice(core, 0));
			assertNull(core.claim());
			assertEquals(revision, core.version());
			assertSame(claim, wild.find(identity, 0));
			assertFalse(specimen.getPersistentData().contains("containment:core"));
		}

		@Test
		void relocatedVersionAlwaysAdvancesEvenOnAFreshCore() {
			assertFalse(core.assign(specimen, service, Long.MAX_VALUE));
			assertFalse(core.assign(specimen, service, 77));
			core.ensureFacility(player, service);
			assertTrue(core.assign(specimen, service, 77));
			assertEquals(78, core.version());
			assertEquals(78, specimen.getPersistentData().getLongOr("containment:version", -1));
			var fresh = place(FacilityBlocks.CORE.get(), new BlockPos(8, 1, 0));
			fresh.ensureFacility(player, service);
			assertFalse(fresh.assign(specimen, service, 79));
			assertTrue(core.release(player, service));
			assertTrue(fresh.assign(specimen, service, 79));
			assertEquals(80, fresh.version());
		}

		@Test
		void legacyImportChecksPositionAndOwnerAndNeverRecreditsAnExistingLedger() {
			var account = UUID.randomUUID();
			var unit = UUID.randomUUID();
			var specimenId = UUID.randomUUID();
			var position = GlobalPos.of(Level.OVERWORLD, core.getBlockPos());
			var old = new CompoundTag();
			var units = new CompoundTag();
			var entry = new CompoundTag();
			entry.store("position", GlobalPos.CODEC, position);
			entry.store("facility", UUIDUtil.CODEC, account);
			entry.putLong("suppressor_cooldown", 521);
			units.put(unit.toString(), entry);
			old.put("units", units);
			var facilities = new CompoundTag();
			var legacy = new CompoundTag();
			legacy.store("supervisor", UUIDUtil.CODEC, worker);
			legacy.putBoolean("shift_active", true);
			legacy.putLong("energy_target", 10);
			legacy.putLong("pending_shift_energy", 12);
			legacy.putLong("settled_energy", 21);
			var research = new CompoundTag();
			var progress = new CompoundTag();
			progress.putLong("points", 7);
			progress.store("archive_stages", Identifier.CODEC.listOf(), List.of(STAGE));
			progress.store("blueprints", Identifier.CODEC.listOf(), List.of(RULE));
			research.put(COW.toString(), progress);
			legacy.put("research", research);
			var specimens = new CompoundTag();
			var subject = new CompoundTag();
			subject.putString("state", "CONTAINED");
			subject.store("unit", GlobalPos.CODEC, position);
			subject.store("unit_id", UUIDUtil.CODEC, unit);
			subject.store("entity", UUIDUtil.CODEC, specimen.getUUID());
			subject.store("definition", Identifier.CODEC, COW);
			subject.putLong("claim_version", 17);
			subject.putInt("qliphoth", 2);
			subject.putLong("meltdown_expire_game_time", 1200);
			specimens.put(specimenId.toString(), subject);
			legacy.put("specimens", specimens);
			facilities.put(account.toString(), legacy);
			old.put("facilities", facilities);
			var original = old.copy();
			var reader = new LegacyFacilities(old);
			var storage = level.getDataStorage();
			doReturn(reader).when(storage).get(any());
			var coreTag = new CompoundTag();
			coreTag.store("facility_id", UUIDUtil.CODEC, account);
			coreTag.store("unit_id", UUIDUtil.CODEC, unit);
			coreTag.store("specimen_id", UUIDUtil.CODEC, specimenId);
			var wrong = GlobalPos.of(Level.NETHER, core.getBlockPos());
			assertTrue(reader.core(server, account, unit, wrong, specimenId).isEmpty());
			assertTrue(reader.station(UUID.randomUUID(), unit, position, true).isEmpty());
			var conflicting = old.copy();
			var duplicates = conflicting.getCompoundOrEmpty("facilities").getCompoundOrEmpty(account.toString())
					.getCompoundOrEmpty("specimens");
			duplicates.put(UUID.randomUUID().toString(), subject.copy());
			assertTrue(new LegacyFacilities(conflicting).core(server, account, unit, position, specimenId).isEmpty());
			assertTrue(service.progress(player, account, COW).isEmpty());
			core.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, coreTag));
			core.onLoad();
			assertEquals(17, core.version());
			var ledger = FacilityLedger.get(server);
			var occupied = ledger.occupancy(account, unit);
			assertEquals(specimenId, occupied.specimen());
			var preIndex = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow().asCompound().orElseThrow();
			preIndex.getCompoundOrEmpty(account.toString()).remove("rooms");
			var upgraded = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, preIndex).getOrThrow();
			assertTrue(upgraded.importAccount(account, worker, legacy, ToolPrograms.current(server), reader));
			assertNull(upgraded.occupancy(account, unit));
			assertEquals(1, reader.unloadedRooms(worker, Set.of()));
			assertEquals(0, reader.unloadedRooms(worker, Set.of(account)));
			assertTrue(ledger.releaseRoom(account, occupied));
			assertTrue(reader.importAccount(server, account, worker));
			assertTrue(ledger.occupancy(account, unit).vacant());
			assertEquals(2, core.counter());
			assertEquals(specimen.getUUID(), core.claim().entity());
			assertEquals(1200, FacilityLedger.get(server).deadline(account, unit));
			assertEquals(7, service.progress(player, account, COW).orElseThrow().researchPoints());
			assertTrue(service.progress(player, account, COW).orElseThrow().unlockedStages().contains(STAGE));
			assertTrue(service.available(player, account, COW).containsKey(RULE));
			assertEquals(core.link(), reader.station(worker, account, position, false).orElseThrow());
			assertEquals(core.link(), reader.station(worker, unit, position, true).orElseThrow());
			assertTrue(service.settleShift(player, account));
			assertTrue(reader.core(server, account, unit, position, specimenId).isPresent());
			assertEquals(33, service.progress(player, account, COW).orElseThrow().settledEnergy());
			assertFalse(service.settleShift(player, account));
			assertEquals(original, old);
			assertFalse(reader.isDirty());
			var pending = old.copy();
			var record = pending.getCompoundOrEmpty("facilities").getCompoundOrEmpty(account.toString())
					.getCompoundOrEmpty("specimens").getCompoundOrEmpty(specimenId.toString());
			record.putString("state", "RELOCATING");
			record.putLong("migration_expire_game_time", 2400);
			var moving = new LegacyFacilities(pending).core(server, account, unit, position, specimenId).orElseThrow();
			assertEquals(specimen.getUUID(), moving.recovery().entity().orElseThrow());
			assertEquals(2400, moving.recovery().deadline());
			assertTrue(new LegacyFacilities(pending).rooms(account, worker).isEmpty());
			assertNull(moving.claim());
			record.remove("entity");
			assertTrue(new LegacyFacilities(pending).core(server, account, unit, position, specimenId).isEmpty());
			record.putString("state", "REVIVING");
			record.putLong("revive_expire_game_time", 1200);
			var recovering = new LegacyFacilities(pending).core(server, account, unit, position, specimenId).orElseThrow();
			assertEquals(1200, recovering.recovery().deadline());
			assertEquals(specimenId, new LegacyFacilities(pending).rooms(account, worker).get(unit).specimen());
			assertEquals(17, recovering.revision());
			assertTrue(recovering.recovery().entity().isEmpty());
			record.store("unit_id", UUIDUtil.CODEC, UUID.randomUUID());
			assertTrue(new LegacyFacilities(pending).core(server, account, unit, position, specimenId).isEmpty());
		}

		@Test
		void frameControllerRequiresAnIntactBoundDoorAndTracksItsPhysicalState() {
			var position = DOOR.east();
			var control = FacilityBlocks.FRAME.get().defaultBlockState().setValue(FrameControl.NODE, true)
					.setValue(DoorBlock.FACING, Direction.SOUTH);
			blocks.put(position, control);
			var access = new DoorAccess(position, control);
			access.setLevel(level);
			doReturn(access).when(level).getBlockEntity(position);
			var base = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
			blocks.put(DOOR, base);
			blocks.put(DOOR.above(), base.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
			assertNull(FacilityRoom.scan(level, core));
			assertTrue(access.bindFrame(player));
			assertFalse(FacilityRoom.scan(level, core).open());
			blocks.put(DOOR, base.setValue(DoorBlock.OPEN, true));
			assertNull(FacilityRoom.scan(level, core));
			blocks.put(DOOR.above(), blocks.get(DOOR.above()).setValue(DoorBlock.OPEN, true));
			assertTrue(FacilityRoom.scan(level, core).open());
			blocks.remove(DOOR);
			assertNull(FacilityRoom.scan(level, core));
		}

		@Test
		void legacyDoorIdentitiesPairOnlyReciprocalLinksAndKeepDamageWhilePartnerIsUnloaded() {
			var other = DOOR.north(3);
			var inner = GlobalPos.of(Level.OVERWORLD, DOOR);
			var outer = GlobalPos.of(Level.OVERWORLD, other);
			var unit = new CompoundTag();
			unit.store("doors", GlobalPos.CODEC.listOf(), List.of(inner, outer));
			var left = new CompoundTag();
			left.store("door", GlobalPos.CODEC, inner);
			left.store("value", GlobalPos.CODEC, outer);
			var right = new CompoundTag();
			right.store("door", GlobalPos.CODEC, outer);
			right.store("value", GlobalPos.CODEC, inner);
			var damage = new CompoundTag();
			damage.store("door", GlobalPos.CODEC, inner);
			damage.putInt("value", 80);
			unit.store("door_damage", CompoundTag.CODEC.listOf(), List.of(damage));
			unit.store("airlocks", CompoundTag.CODEC.listOf(), List.of(left));
			assertNull(new LegacyFixtures(core.link(), unit).partner(DOOR));
			unit.store("airlocks", CompoundTag.CODEC.listOf(), List.of(left, right));
			var links = new LegacyFixtures(core.link(), unit);
			var access = new DoorAccess(DOOR, blocks.get(DOOR));
			var partner = new DoorAccess(other, blocks.get(DOOR));
			access.setLevel(level);
			partner.setLevel(level);
			blocks.put(other, blocks.get(DOOR));
			doReturn(access).when(level).getBlockEntity(DOOR);
			doReturn(partner).when(level).getBlockEntity(other);
			when(level.isLoaded(other)).thenReturn(false);
			assertFalse(links.apply(level, core, null));
			assertEquals(80, access.damage());
			assertFalse(access.canOpen(level));
			verify(level, never()).getBlockEntity(other);
			when(level.isLoaded(other)).thenReturn(true);
			assertTrue(links.apply(level, core, null));
			assertEquals(other, access.paired());
			assertEquals(DOOR, partner.paired());
		}

		@Test
		void interlockChecksBothDoorIdentitiesAndNeverReadsAnUnloadedPartner() {
			var outer = DOOR.north(3);
			var innerAccess = new DoorAccess(DOOR, blocks.get(DOOR));
			var outerAccess = new DoorAccess(outer, blocks.get(DOOR));
			blocks.put(outer, blocks.get(DOOR));
			blocks.put(outer.above(), blocks.get(DOOR.above()));
			doReturn(innerAccess).when(level).getBlockEntity(DOOR);
			doReturn(outerAccess).when(level).getBlockEntity(outer);
			var linker = stack(FacilityBlocks.LINKER.get(), 1);
			for (var access : List.of(innerAccess, outerAccess)) {
				access.setLevel(level);
				access.initialize(player);
				core.link(player, linker);
				assertTrue(access.select(player, linker));
			}
			assertTrue(innerAccess.select(player, linker));
			assertTrue(outerAccess.select(player, linker));
			assertEquals(outer, innerAccess.paired());
			assertEquals(DOOR, outerAccess.paired());
			assertTrue(innerAccess.canOpen(level));
			door(Direction.SOUTH, true);
			assertFalse(outerAccess.canOpen(level));
			door(Direction.SOUTH, false);
			when(level.isLoaded(outer)).thenReturn(false);
			clearInvocations(level);
			assertFalse(innerAccess.canOpen(level));
			verify(level, never()).getBlockEntity(outer);
			when(level.isLoaded(outer)).thenReturn(true);
			var replacement = new DoorAccess(outer, blocks.get(outer));
			replacement.setLevel(level);
			replacement.initialize(player);
			doReturn(replacement).when(level).getBlockEntity(outer);
			assertFalse(innerAccess.canOpen(level));
			assertTrue(innerAccess.select(player, linker));
			assertTrue(innerAccess.select(player, linker));
			assertTrue(innerAccess.canOpen(level));
		}

		@Test
		void fullGateUsesOneAnchorAndFailsClosedWhenAnyPartIsMissing() {
			for (var facing : Direction.Plane.HORIZONTAL) {
				for (int index = 1; index < 6; index++) {
					assertEquals(DOOR, GatePart.anchor(SecurityGate.cell(DOOR, facing, index), SecurityGate.part(facing, index)));
				}
			}
			var facing = Direction.SOUTH;
			var gate = FacilityBlocks.ENERGY.get().defaultBlockState().setValue(SecurityGate.LARGE, true)
					.setValue(DoorBlock.FACING, facing).setValue(DoorBlock.OPEN, false);
			blocks.put(DOOR, gate);
			for (int index = 1; index < 6; index++) {
				var pos = SecurityGate.cell(DOOR, facing, index);
				blocks.put(pos, SecurityGate.part(facing, index));
				blocks.put(pos.north(), Blocks.AIR.defaultBlockState());
			}
			core = place(FacilityBlocks.CORE.get(), new BlockPos(0, 1, 3));
			var side = core.getBlockState().setValue(DoorBlock.FACING, Direction.EAST);
			blocks.put(core.getBlockPos(), side);
			core.setBlockState(side);
			var room = FacilityRoom.scan(level, core);
			assertNotNull(room);
			assertFalse(room.energized(level));
			when(level.hasNeighborSignal(DOOR.above(2))).thenReturn(true);
			assertTrue(room.energized(level));
			when(specimen.level()).thenReturn(level);
			core.ensureFacility(player, service);
			assertTrue(core.register(level, service));
			assertTrue(ContainmentField.blocks(specimen, Level.OVERWORLD, OUTSIDE));
			assertFalse(ContainmentField.blocks(specimen, Level.OVERWORLD, INSIDE));
			assertTrue(ContainmentField.blocks(specimen, Level.NETHER, INSIDE));
			blocks.remove(SecurityGate.cell(DOOR, facing, 5));
			assertNull(FacilityRoom.scan(level, core));
			assertFalse(ContainmentField.blocks(specimen, Level.NETHER, INSIDE));
		}

		@Test
		void suppressorCooldownIsSharedSavedAndRequiresPower() {
			var suppressor = new BlockPos(3, 1, 6);
			blocks.put(suppressor, FacilityBlocks.SUPPRESSOR.get().defaultBlockState());
			var room = FacilityRoom.scan(level, core);
			assertNotNull(room);
			assertEquals(0.3, room.stability(level, 5), 0.001);
			assertTrue(ObservationWindow.allows(INSIDE.getCenter(), DOOR, Direction.SOUTH));
			assertFalse(ObservationWindow.allows(OUTSIDE.getCenter(), DOOR, Direction.SOUTH));
			core.ensureFacility(player, service);
			assertTrue(core.register(level, service));
			var risk = new WorkRisk(1, true, Map.of());
			when(level.hasNeighborSignal(suppressor)).thenReturn(true);
			assertFalse(core.decreaseCounter(specimen, risk, room));
			var tag = core.saveWithoutMetadata(RegistryAccess.EMPTY);
			core.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, tag));
			when(level.getGameTime()).thenReturn(199L);
			assertTrue(core.decreaseCounter(specimen, risk, room));
			assertTrue(core.register(level, service));
			when(level.getGameTime()).thenReturn(200L);
			assertFalse(core.decreaseCounter(specimen, risk, room));
			when(level.getGameTime()).thenReturn(400L);
			when(level.hasNeighborSignal(suppressor)).thenReturn(false);
			assertTrue(core.decreaseCounter(specimen, risk, room));
		}

		@Test
		void rejectsReversedOrIncompleteDoorsObstructionsCompetingCoresAndHoles() {
			assertNotNull(FacilityRoom.scan(level, core));
			door(Direction.NORTH, false);
			assertNull(FacilityRoom.scan(level, core));
			door(Direction.SOUTH, true);
			assertFalse(core.register(level, service));
			door(Direction.SOUTH, false);
			blocks.remove(DOOR.above());
			assertNull(FacilityRoom.scan(level, core));
			door(Direction.SOUTH, false);
			blocks.remove(OUTSIDE);
			assertNull(FacilityRoom.scan(level, core));
			blocks.put(OUTSIDE, Blocks.AIR.defaultBlockState());
			blocks.put(terminal.getBlockPos(), core.getBlockState());
			assertNull(FacilityRoom.scan(level, core));
			blocks.put(terminal.getBlockPos(), terminal.getBlockState());
			blocks.put(new BlockPos(3, 1, 6), Blocks.AIR.defaultBlockState());
			blocks.put(new BlockPos(3, 1, 7), Blocks.AIR.defaultBlockState());
			for (int depth = 8; depth <= 20; depth++) blocks.put(new BlockPos(3, 1, depth), Blocks.AIR.defaultBlockState());
			assertNull(FacilityRoom.scan(level, core));
		}

		@Test
		void unloadedChunkIsNeverReadAndCannotFinishWork() {
			reserve();
			move(INSIDE);
			advance(1);
			clearInvocations(level);
			when(level.isLoaded(OUTSIDE)).thenReturn(false);
			advance(1);
			assertTrue(service.status(player, core.facility(), core.link().unit()).isEmpty());
			assertNull(FacilityRoom.scan(level, core));
			verify(level, never()).getBlockState(OUTSIDE);
		}

		@Test
		void ownershipRevisionDistanceReloadAndReplacementInvalidateOpenDialogs() {
			var tag = choice(core, 0);
			move(new BlockPos(40, 1, 0));
			click(tag);
			move(OUTSIDE);
			click(tag);
			assertNull(core.claim());
			tag = choice(core, 0);
			reload(8, COW);
			click(tag);
			assertNull(core.claim());
			click(choice(core, 0));
			var release = choice(core, 0);
			assertTrue(core.release(player, service));
			assertTrue(core.register(level, service));
			click(release);
			assertNotNull(core.claim());
			var begin = choice(console, 0);
			begin.putString("target", "3");
			place(FacilityBlocks.CONSOLE.get(), console.getBlockPos());
			click(begin);
			assertFalse(service.progress(player, core.facility(), COW).orElseThrow().active());
			place(FacilityBlocks.CORE.get(), core.getBlockPos());
			assertNull(terminal.core(player));
		}

		@Test
		void persistentIdentitySurvivesRoundTripAndOnlyUnusedCoresJoin() {
			click(choice(core, 0));
			for (var node : List.of(core, terminal)) {
				var data = node.saveWithoutMetadata(RegistryAccess.EMPTY);
				var restored = new StationNode(node.getBlockPos(), node.getBlockState());
				restored.setLevel(level);
				restored.loadWithComponents(TagValueInput.create(new ProblemReporter.Collector(), RegistryAccess.EMPTY, data));
				nodes.put(node.getBlockPos(), restored);
				assertEquals(node.link(), restored.link());
				assertEquals(node.facility(), restored.facility());
				assertEquals(node.version(), restored.version());
				assertEquals(node.claim(), restored.claim());
				assertEquals(core.link(), restored.core(player).link());
			}
			core = nodes.get(core.getBlockPos());
			var other = place(FacilityBlocks.CORE.get(), new BlockPos(7, 1, 0));
			bind(other);
			assertEquals(core.facility(), other.facility());
			var used = place(FacilityBlocks.CORE.get(), new BlockPos(8, 1, 0));
			used.ensureFacility(player, service);
			bind(used);
			assertNotEquals(core.facility(), used.facility());
		}
	}

	@Test
	void facilityRulesControlBothPricesAndMeltdownTiming() {
		var settings = new FacilitySettings();
		var pack = pack("containment/facility_rules", Identifier.parse("lobecorp:default"), """
				{"hire_emeralds":3,"extract_energy":6,"meltdown_interval":100,"meltdown_duration":60,"echo_shards":0}
				""");
		settings.apply(settings.prepare(pack, null), pack, null);
		doReturn(settings).when(managers).getListener(FacilitySettings.KEY);
		var rules = FacilitySettings.get(server);
		assertEquals(6, rules.extractEnergy());
		assertEquals(0, rules.echoShards());
		assertEquals(16, rules.exchangeEmeralds());
		slots[2] = stack(Items.EMERALD, 4);
		assertEquals(Map.of(2, 3), Employees.fee(inventory, rules.hireEmeralds()));
		assertTrue(service.beginShift(player, assignment.facility(), 9));
		var ledger = FacilityLedger.get(server);
		assertFalse(ledger.schedule(assignment.facility(), assignment.unit(), 99, rules.meltdownInterval(), rules.meltdownDuration()));
		assertTrue(ledger.schedule(assignment.facility(), assignment.unit(), 100, rules.meltdownInterval(), rules.meltdownDuration()));
		assertEquals(160, ledger.deadline(assignment.facility(), assignment.unit()));
	}

	@Test
	void noRoomForAnEggNeverConsumesCurrencyAndAnEmptiedSlotIsUsable() {
		Arrays.setAll(slots, slot -> stack(Items.DIRT, 64));
		slots[3] = stack(Items.EMERALD, 17);
		assertNull(SpecimenIntake.payment(inventory, Items.EMERALD, 16));
		slots[3] = stack(Items.EMERALD, 16);
		var payment = SpecimenIntake.payment(inventory, Items.EMERALD, 16);
		assertEquals(3, payment.slot());
		assertEquals(Map.of(3, 16), payment.materials());
		verify(inventory, never()).removeItem(anyInt(), anyInt());
	}

	@Test
	void cameraSelectionIsLimitedToUniqueCurrentSquadMembers() {
		var staff = UUID.randomUUID();
		var other = UUID.randomUUID();
		var roster = List.of(staff, other);
		assertTrue(ConductorPanel.validSelection(roster, List.of()));
		assertTrue(ConductorPanel.validSelection(roster, List.of(other)));
		assertFalse(ConductorPanel.validSelection(roster, List.of(staff, staff)));
		assertFalse(ConductorPanel.validSelection(roster, List.of(UUID.randomUUID())));
		assertFalse(ConductorPanel.validSelection(List.of(other), roster));
	}

	@Test
	void fruitOrdersUseTheSavedCooldownAndRejectAnotherOrderDuringWindup() {
		var fruit = mock(Violet.class);
		var burst = Identifier.parse("lobecorp:fruit_self_destruct");
		var attack = Identifier.parse("lobecorp:fruit_attack");
		var navigation = mock(PathNavigation.class);
		var synced = mock(SynchedEntityData.class);
		when(fruit.getEntityData()).thenReturn(synced);
		when(fruit.getNavigation()).thenReturn(navigation);
		when(fruit.level()).thenReturn(level);
		when(fruit.isAlive()).thenReturn(true);
		doReturn(Violet.FRUIT.get()).when(fruit).getType();
		when(fruit.commandSkills()).thenCallRealMethod();
		when(fruit.commandSkill(any(), any())).thenCallRealMethod();
		when(fruit.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenReturn(Map.of(burst, 12L, attack, 35L));
		assertEquals(List.of(new Offer(burst, false, 12)), CommandSkills.available(fruit));
		assertFalse(fruit.commandSkill(burst, fruit));
		when(fruit.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenReturn(Map.of(attack, 35L));
		assertTrue(fruit.commandSkill(burst, fruit));
		assertFalse(fruit.commandSkill(burst, fruit));
		assertEquals(List.of(new Offer(burst, false, 102)), CommandSkills.available(fruit));
		verify(navigation).stop();
	}

	@Test
	void skillOrdersRecheckTheLiveOfferAndTargetInsteadOfTrustingTheDisplayedCooldown() {
		var caster = mock(Mob.class, withSettings().extraInterfaces(CommandSkills.class));
		var provider = (CommandSkills) caster;
		var target = mock(Mob.class);
		var victim = UUID.randomUUID();
		var unit = UUID.randomUUID();
		var data = mock(ConductorData.class);
		when(level.getEntity(victim)).thenReturn(target);
		when(caster.getUUID()).thenReturn(unit);
		var membership = mock(ConductorData.Unit.class);
		when(membership.team()).thenReturn("supervisor/" + worker);
		when(data.unit(unit)).thenReturn(membership);
		when(data.update(eq(caster), any())).thenReturn(true);
		var skill = new Offer(RULE, true, 0);
		var order = new ConductorPanel.Control(worker, -3, victim, BlockPos.ZERO, List.of(unit), List.of(skill));
		when(provider.commandSkills()).thenReturn(List.of(new Offer(RULE, true, 20)));
		assertFalse(ConductorPanel.cast(player, data, caster, order));
		when(provider.commandSkills()).thenReturn(List.of(skill));
		when(player.hasLineOfSight(target)).thenReturn(true);
		when(caster.hasLineOfSight(target)).thenReturn(true);
		assertFalse(ConductorPanel.cast(player, data, caster, order));
		when(data.canTarget(unit, target)).thenReturn(true);
		when(provider.commandSkill(RULE, target)).thenReturn(true);
		assertTrue(ConductorPanel.cast(player, data, caster, order));
		when(caster.hasLineOfSight(target)).thenReturn(false);
		assertFalse(ConductorPanel.cast(player, data, caster, order));
		verify(provider).commandSkill(RULE, target);
	}

	@Test
	void onlyTheSupervisorCanCommandIdleEmployeesInRange() {
		var employee = mock(Employee.class);
		when(employee.level()).thenReturn(level);
		when(employee.isAlive()).thenReturn(true);
		assertFalse(ConductorPanel.permitted(player, employee));
		when(employee.supervisedBy(worker)).thenReturn(true);
		assertTrue(ConductorPanel.permitted(player, employee));
		when(employee.onDuty()).thenReturn(true);
		assertFalse(ConductorPanel.permitted(player, employee));
		when(employee.onDuty()).thenReturn(false);
		when(player.distanceToSqr(employee)).thenReturn(65D * 65);
		assertFalse(ConductorPanel.permitted(player, employee));
	}

	@Test
	void everyFormationHasDistinctGroundSlotsAroundTheAnchor() {
		var origin = new BlockPos(8, 73, 8);
		for (int size = 1; size <= 32; size++) {
			var slots = new HashSet<Vec3>();
			for (int index = 0; index < size; index++) {
				var slot = ConductorPanel.slot(origin, index, size);
				assertEquals(73, slot.y);
				assertTrue(slot.distanceToSqr(origin.getCenter()) < 64);
				assertTrue(slots.add(slot));
			}
		}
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
		assertEquals(catalog, service.tool(Identifier.parse("lobecorp:theresia")).isPresent());
		assertEquals(catalog, service.tool(Identifier.parse("lobecorp:old_faith_and_promise")).isPresent());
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
