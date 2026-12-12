package org.unitego.containment;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.unitego.lobecorp.integration.HeadlessTestServer;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;
import org.unitego.seedoflight.api.containment.WorkContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("headless-game")
@Timeout(180)
class IndependentWorldTest {
	private static final Identifier SPECIES = Identifier.parse("lobecorp:der_freischutz");
	private static final BlockPos CORE = new BlockPos(6, 65, 6);
	private static final BlockPos GATE = CORE.east(3);

	@Test
	void newWorldSurvivesRestart(@TempDir Path directory) throws Exception {
		var profile = new GameProfile(UUID.randomUUID(), "Supervisor");
		UUID facility;
		try (var server = HeadlessTestServer.start(directory)) {
			var service = verifyProviders(server);
			checkGifts(server);
			var level = server.overworld();
			server.loadTickingChunk(CORE);
			var player = server.createPlayer(profile);
			player.setPos(Vec3.atBottomCenterOf(CORE.south(2)));
			place(player, CORE, FacilityBlocks.CORE.get());
			var core = assertInstanceOf(StationNode.class, level.getBlockEntity(CORE));
			assertTrue(core.accessible(player));
			core.ensureFacility(player, service);
			facility = core.facility();
			assertFalse(service.beginShift(server.createPlayer("Visitor"), facility, 30));
			assertTrue(service.beginShift(player, facility, 30));
			place(player, GATE, FacilityBlocks.BLAST.get());
			checkGate(level, false);
			FacilityBlocks.BLAST.get().setOpen(player, level, level.getBlockState(GATE), GATE, true);
			checkGate(level, true);
			server.tick(5);
		}
		assertTrue(Files.isRegularFile(directory.resolve("test-world/level.dat")));
		try (var server = HeadlessTestServer.start(directory)) {
			var service = verifyProviders(server);
			server.loadTickingChunk(CORE);
			var core = assertInstanceOf(StationNode.class, server.overworld().getBlockEntity(CORE));
			assertEquals(facility, core.facility());
			assertEquals(profile.id(), core.owner());
			var progress = service.progress(server.createPlayer(profile), facility, SPECIES).orElseThrow();
			assertTrue(progress.active());
			assertEquals(30, progress.target());
			checkGate(server.overworld(), true);
		}
	}

	private static void checkGifts(HeadlessTestServer server) {
		var worker = server.createPlayer("GiftTest", RandomSource.create(123));
		var context = new WorkContext(server.overworld(), worker, worker.getUUID(), SPECIES,
				Identifier.parse("lobecorp:instinct"), 10, 10);
		var gifts = new ArrayList<ItemStack>();
		for (int attempt = 0; attempt < 256; attempt++) WorkCompletedEvent.post(context, gifts::add);
		var mods = ModList.get();
		assertEquals(mods.isLoaded("ego_abnormalities") && mods.isLoaded("ego_curios"), !gifts.isEmpty());
		for (var stack : gifts) {
			assertEquals(Identifier.parse("lobecorp:magic_bullet_curios"), BuiltInRegistries.ITEM.getKey(stack.getItem()));
			assertEquals(1, stack.getCount());
		}
	}

	private static FacilityService verifyProviders(HeadlessTestServer server) {
		var mods = ModList.get();
		assertFalse(mods.isLoaded("lobecorp"));
		assertTrue(mods.isLoaded("seed_of_light"));
		assertTrue(mods.isLoaded("containment"));
		var coordinates = System.getProperty("containment.testMods");
		boolean catalog = coordinates.contains(":EGO-Abnormalities:");
		assertEquals(catalog, mods.isLoaded("ego_abnormalities"));
		assertEquals(coordinates.contains(":EGO-Equipment:"), mods.isLoaded("ego_equipment"));
		assertEquals(coordinates.contains(":EGO-Curios:"), mods.isLoaded("ego_curios"));
		var service = FacilityService.find(server).orElseThrow();
		assertEquals(catalog, service.program(SPECIES).isPresent());
		assertEquals(catalog, service.tool(Identifier.parse("lobecorp:theresia")).isPresent());
		return service;
	}

	private static void place(ServerPlayer player, BlockPos pos, Block block) {
		var level = player.level();
		level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
		var stack = new ItemStack(block);
		player.setItemInHand(InteractionHand.MAIN_HAND, stack);
		var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
		assertTrue(stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction());
		assertTrue(level.getBlockState(pos).is(block));
	}

	private static void checkGate(ServerLevel level, boolean open) {
		var state = level.getBlockState(GATE);
		assertTrue(state.is(FacilityBlocks.BLAST.get()));
		assertTrue(state.getValue(SecurityGate.LARGE));
		assertEquals(open, state.getValue(SecurityGate.OPEN));
		assertTrue(FacilityBlocks.BLAST.get().complete(level, GATE, state));
	}

	@Test
	@EnabledIfSystemProperty(named = "containment.legacyWorldCopy", matches = ".+")
	void importsLegacyCoresOnce(@TempDir Path directory) throws Exception {
		var source = Path.of(System.getProperty("containment.legacyWorldCopy")).toRealPath();
		var copy = directory.resolve("test-world");
		assertTrue(Files.isRegularFile(source.resolve("level.dat")));
		assertFalse(directory.toRealPath().startsWith(source));
		try (var paths = Files.walk(source)) {
			for (var path : paths.toList()) {
				assertFalse(Files.isSymbolicLink(path));
				if (!path.getFileName().toString().equals("session.lock")) Files.copy(path, copy.resolve(source.relativize(path)));
			}
		}
		var file = Path.of("dimensions/minecraft/overworld/data/lobecorp/containment_facilities.dat");
		var data = NbtIo.readCompressed(copy.resolve(file), NbtAccounter.create(16L << 20)).getCompound("data").orElseThrow();
		var units = data.getCompound("units").orElseThrow();
		assertFalse(units.isEmpty());
		for (int load = 0; load < 2; load++) {
			try (var server = HeadlessTestServer.start(directory)) {
				verifyProviders(server);
				for (var id : units.keySet()) {
					var unit = units.getCompound(id).orElseThrow();
					var position = unit.read("position", GlobalPos.CODEC).orElseThrow();
					assertEquals(server.overworld().dimension(), position.dimension());
					var facility = unit.read("facility", UUIDUtil.CODEC).orElseThrow();
					var account = data.getCompoundOrEmpty("facilities").getCompound(facility.toString()).orElseThrow();
					var owner = account.read("supervisor", UUIDUtil.CODEC).orElseThrow();
					server.loadTickingChunk(position.pos());
					server.tick(2);
					var core = assertInstanceOf(StationNode.class, server.overworld().getBlockEntity(position.pos()));
					assertEquals(UUID.fromString(id), core.link().unit());
					assertEquals(facility, core.facility());
					assertEquals(owner, core.owner());
					var progress = FacilityLedger.get(server).progress(owner, facility, SPECIES).orElseThrow();
					assertEquals(account.getLongOr("settled_energy", 0), progress.settledEnergy());
				}
			}
			assertEquals(-1, Files.mismatch(source.resolve(file), copy.resolve(file)));
		}
	}
}
