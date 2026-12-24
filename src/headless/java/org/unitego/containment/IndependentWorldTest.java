package org.unitego.containment;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.attachment.AttachmentHolder;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.lobecorp.integration.HeadlessTestServer;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;
import org.unitego.seedoflight.api.combat.CombatResources;
import org.unitego.seedoflight.api.combat.CombatShields;
import org.unitego.seedoflight.api.combat.ResourceDamageEvent.Resource;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.DangerRating;
import org.unitego.seedoflight.api.combat.DangerRating.Grade;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;
import org.unitego.seedoflight.api.containment.WorkContext;
import org.unitego.seedoflight.api.containment.WorkRisk.Channel;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
		UUID subject;
		UUID remains;
		UUID archive;
		UUID member;
		UUID[] delivered;
		try (var server = HeadlessTestServer.start(directory)) {
			var service = verifyProviders(server);
			checkGifts(server);
			var level = server.overworld();
			server.loadTickingChunk(CORE);
			var nether = server.getLevel(Level.NETHER);
			assertNotNull(nether);
			server.loadTickingChunk(nether, CORE);
			checkSweeperReassembly(server);
			checkResourceRecovery(server);
			checkWarp(server);
			checkViolet(server);
			checkShieldPools(level);
			if (ModList.get().isLoaded("ego_abnormalities")) checkQueen(server);
			// The persistence subject would otherwise be inside the Queen's five-block spin radius.
			var cow = prepareSubject(level);
			checkDrops(level, cow);
			subject = cow.getUUID();
			var snapshot = Remains.capture(level, cow);
			assertEquals(cow.getMaxHealth(), snapshot.getMaxHealth());
			assertEquals(cow.getBbHeight(), snapshot.getBbWidth(), 0.001F);
			assertEquals(cow.getBbWidth() / 2, snapshot.getBbHeight(), 0.001F);
			assertTrue(level.addFreshEntity(snapshot));
			remains = snapshot.getUUID();
			var player = server.createPlayer(profile);
			player.setPos(Vec3.atBottomCenterOf(CORE.south(2)));
			if (ModList.get().isLoaded("ego_equipment")) {
				checkFollowUps(server, player);
				checkCrossbows(server);
			}
			place(player, CORE, FacilityBlocks.CORE.get());
			var core = assertInstanceOf(StationNode.class, level.getBlockEntity(CORE));
			assertTrue(core.accessible(player));
			core.ensureFacility(player, service);
			facility = core.facility();
			if (ModList.get().isLoaded("ego_abnormalities")) {
				checkWild(server, player, facility);
				checkDoctor(level, core, player, service);
			}
			assertFalse(service.beginShift(server.createPlayer("Visitor"), facility, 30));
			assertTrue(service.beginShift(player, facility, 30));
			var programs = WorkPrograms.current(server);
			server.reloadResources(server.getPackRepository().getSelectedIds()).join();
			assertNotSame(programs, WorkPrograms.current(server));
			assertTrue(verifyProviders(server).progress(player, facility, SPECIES).orElseThrow().active());
			checkGifts(server);
			place(player, GATE, FacilityBlocks.BLAST.get());
			checkGate(level, false);
			FacilityBlocks.BLAST.get().setOpen(player, level, level.getBlockState(GATE), GATE, true);
			checkGate(level, true);
			archive = startArchive(server, player, facility);
			delivered = checkPendingDeliveries(server, profile.id());
			member = checkConductor(server, profile.id());
			server.tick(5);
			assertEquals(7.8F, CombatShields.remaining(cow, Channel.PHYSICS), 0.0001F);
		}
		assertTrue(Files.isRegularFile(directory.resolve("test-world/level.dat")));
		try (var server = HeadlessTestServer.start(directory)) {
			assertNotNull(server.getLevel(Backstreets.MIDNIGHT));
			var service = verifyProviders(server);
			server.loadTickingChunk(CORE);
			var core = assertInstanceOf(StationNode.class, server.overworld().getBlockEntity(CORE));
			assertEquals(facility, core.facility());
			assertEquals(profile.id(), core.owner());
			if (ModList.get().isLoaded("ego_abnormalities")) {
				assertTrue(FacilityLedger.get(server).occupancy(facility, core.link().unit()).vacant());
				assertNull(core.claim());
			}
			var progress = service.progress(server.createPlayer(profile), facility, SPECIES).orElseThrow();
			assertTrue(progress.active());
			assertEquals(30, progress.target());
			checkGate(server.overworld(), true);
			var roster = ConductorData.get(server);
			var recruit = assertInstanceOf(Mob.class, server.overworld().getEntity(member));
			assertTrue(ConductorOrders.assigned(recruit));
			assertEquals("supervisor/" + profile.id(), roster.unit(member).team());
			assertFalse(roster.join(recruit, "second"));
			roster.remove(member);
			assertFalse(ConductorOrders.assigned(recruit));
			assertNull(roster.unit(member));
			assertTrue(roster.join(recruit, "second"));
			recruit.discard();
			assertNull(roster.unit(member));
			assertNull(roster.memberInfo(member));
			var restoredRun = Challenges.get(server).run(archive);
			assertNotNull(restoredRun);
			assertEquals(Mode.TRACE, restoredRun.mode());
			assertEquals(facility, restoredRun.facility());
			LegacyDeliveries.tick(server);
			assertNotNull(LegacyFacilities.read(server));
			for (var identity : delivered) assertNull(server.overworld().getEntity(identity));
			var restored = assertInstanceOf(LivingEntity.class, server.overworld().getEntity(subject));
			assertEquals(0.5D, restored.getAttribute(CombatAttributes.DAMAGE_TAKEN).getBaseValue());
			assertEquals(900L, restored.getExistingDataOrNull(CombatAttachments.RECOVERY));
			assertEquals(new CombatAttachments.Balances(8.35F, 4, 20, 10), restored.getExistingDataOrNull(CombatAttachments.RESOURCES));
			var state = restored.getData(CombatAttachments.BREAK);
			assertFalse(state.getBooleanOr("panic_broken", true));
			assertTrue(state.getBooleanOr("soul_broken", false));
			assertEquals("example:custom", state.getStringOr("panic_type", ""));
			assertEquals(7.8F, CombatShields.remaining(restored, Channel.PHYSICS), 0.0001F);
			var snapshot = assertInstanceOf(Remains.class, server.overworld().getEntity(remains));
			assertEquals("minecraft:cow", snapshot.snapshot().getStringOr("id", ""));
			checkVisual(server.overworld(), snapshot);
		}
	}

	private static UUID checkConductor(HeadlessTestServer server, UUID supervisor) {
		var level = server.overworld();
		var recruit = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
		assertNotNull(recruit);
		recruit.setPos(Vec3.atBottomCenterOf(CORE.south(5)));
		assertTrue(level.addFreshEntity(recruit));
		var roster = ConductorData.get(server);
		var team = "supervisor/" + supervisor;
		roster.putTeam(team);
		roster.putTeam("second");
		assertTrue(roster.join(recruit, team));
		assertFalse(roster.join(recruit, "second"));
		assertEquals(team, roster.unit(recruit.getUUID()).team());
		return recruit.getUUID();
	}

	private static UUID[] checkPendingDeliveries(HeadlessTestServer server, UUID owner) {
		var level = server.overworld();
		var position = GlobalPos.of(level.dimension(), CORE.above(2));
		var facility = UUID.randomUUID();
		var source = new CompoundTag();
		var accounts = new CompoundTag();
		var account = new CompoundTag();
		account.store("supervisor", UUIDUtil.CODEC, owner);
		account.putLong("pending_shift_energy", 0);
		account.putLong("settled_energy", 1);
		account.put("research", new CompoundTag());
		var specimens = new CompoundTag();
		var ids = new UUID[]{UUID.randomUUID(), UUID.randomUUID()};
		for (var id : ids) {
			boolean shell = id.equals(ids[0]);
			var record = new CompoundTag();
			record.store("definition", Identifier.CODEC, SPECIES);
			record.store("last_position", GlobalPos.CODEC, position);
			record.putString("state", shell ? "WILD_EGG_SHELL" : "DORMANT_EGG");
			record.putBoolean(shell ? "pending_shell_spawn" : "pending_recovery_drop", true);
			record.putLong("claim_version", 9);
			specimens.put(id.toString(), record);
		}
		account.put("specimens", specimens);
		accounts.put(facility.toString(), account);
		source.put("facilities", accounts);
		level.getDataStorage().set(LegacyFacilities.TYPE, new LegacyFacilities(source));
		var shellId = new LegacyDeliveries.Pending(facility, owner, SPECIES, position, 9, true).identity(ids[0]);
		var dropId = new LegacyDeliveries.Pending(facility, owner, SPECIES, position, 9, false).identity(ids[1]);
		var nether = server.getLevel(Level.NETHER);
		assertNotNull(nether);
		var other = new ItemEntity(nether, CORE.getX(), CORE.getY(), CORE.getZ(), new ItemStack(Items.STONE));
		other.setUUID(dropId);
		assertTrue(nether.addFreshEntity(other));
		assertSame(other, nether.getEntity(dropId));
		LegacyDeliveries.tick(server);
		assertNull(level.getEntity(dropId));
		other.discard();
		LegacyDeliveries.tick(server);
		var shell = assertInstanceOf(EggShell.class, level.getEntity(shellId));
		var drop = assertInstanceOf(ItemEntity.class, level.getEntity(dropId));
		var token = drop.getItem().get(FacilityBlocks.TOKEN.get());
		assertNotNull(token);
		assertEquals(ids[1], token.specimen());
		assertEquals(9, token.version());
		var claims = WildClaims.get(server);
		assertTrue(claims.remove(ids[0], claims.find(ids[0], level.getGameTime())));
		shell.discard();
		drop.discard();
		LegacyDeliveries.tick(server);
		assertNull(level.getEntity(shellId));
		assertNull(level.getEntity(dropId));
		return new UUID[]{shellId, dropId};
	}

	private static void checkCrossbows(HeadlessTestServer server) {
		var level = server.overworld();
		var shooter = server.createPlayer("Archer");
		shooter.setPos(Vec3.atBottomCenterOf(CORE.above(6)));
		var hand = InteractionHand.MAIN_HAND;
		var ammo = new ItemStack(Items.ARROW, 4);
		shooter.setItemInHand(InteractionHand.OFF_HAND, ammo);
		int count = ammo.getCount();
		for (var name : List.of("screaming_wedge", "faint_aroma", "hypocrisy")) {
			var key = Identifier.fromNamespaceAndPath("lobecorp", name + "_weapon");
			var bow = assertInstanceOf(CrossbowItem.class, BuiltInRegistries.ITEM.getOptional(key).orElseThrow());
			var stack = new ItemStack(bow);
			shooter.setItemInHand(hand, stack);
			Virtues.setPoints(shooter, VirtueType.PRUDENCE, 15);
			assertSame(InteractionResult.FAIL, stack.use(level, shooter, hand));
			assertEquals(count, ammo.getCount());
			Virtues.setPoints(shooter, VirtueType.PRUDENCE, 45);
			assertSame(InteractionResult.CONSUME, stack.use(level, shooter, hand));
			int remaining = stack.getUseDuration(shooter) - CrossbowItem.getChargeDuration(stack, shooter);
			stack.onUseTick(level, shooter, remaining);
			assertTrue(bow.releaseUsing(stack, level, shooter, remaining));
			shooter.stopUsingItem();
			assertTrue(CrossbowItem.isCharged(stack));
			assertEquals(--count, ammo.getCount());
			assertSame(InteractionResult.CONSUME, stack.use(level, shooter, hand));
			assertFalse(CrossbowItem.isCharged(stack));
			var arrows = level.getEntitiesOfClass(AbstractArrow.class, shooter.getBoundingBox().inflate(3),
					arrow -> arrow.getOwner() == shooter);
			assertEquals(1, arrows.size());
			arrows.getFirst().discard();
		}
	}

	private static void checkFollowUps(HeadlessTestServer server, ServerPlayer player) {
		var level = server.overworld();
		var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse("lobecorp:amita_weapon")).orElseThrow();
		for (var virtue : VirtueType.values()) Virtues.setPoints(player, virtue, 45);
		for (boolean replace : new boolean[]{false, true}) {
			var target = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
			assertNotNull(target);
			target.setNoAi(true);
			target.setNoGravity(true);
			target.setPos(player.position().add(0, 0, 2));
			assertTrue(level.addFreshEntity(target));
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
			float initial = target.getHealth();
			assertTrue(target.hurtServer(level, player.damageSources().playerAttack(player), 1));
			assertEquals(initial - 1, target.getHealth());
			if (replace) player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
			server.tick(3);
			assertEquals(initial - (replace ? 1 : 3), target.getHealth());
			target.discard();
		}
	}

	private static void checkDoctor(ServerLevel level, StationNode core, ServerPlayer player, FacilityService service) {
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(IncidentBook.DOCTOR).orElseThrow();
		var doctor = assertInstanceOf(Mob.class, type.create(level, EntitySpawnReason.COMMAND));
		doctor.setPos(player.position().add(2, 0, 0));
		assertTrue(level.addFreshEntity(doctor));
		assertTrue(core.assign(doctor, service, 0));
		var ledger = FacilityLedger.get(level.getServer());
		var first = ledger.occupancy(core.facility(), core.link().unit());
		assertEquals(doctor.getUUID(), first.specimen());
		assertFalse(WildClaims.reserve(player, core.facility(), doctor));
		long version = core.version();
		for (int index = 0; index < 11; index++) {
			var worker = UUID.randomUUID();
			core.bless(level, doctor, worker);
			core.bless(level, doctor, worker);
		}
		assertEquals(IncidentBook.DOCTOR, core.claim().species());
		core.bless(level, doctor, UUID.randomUUID());
		assertEquals(IncidentBook.WHITE_NIGHT, core.claim().species());
		assertEquals(version + 1, core.version());
		assertTrue(doctor.isRemoved());
		var replacement = assertInstanceOf(Mob.class, level.getEntity(core.claim().entity()));
		assertEquals(doctor.getUUID(), replacement.getPersistentData().read("containment:specimen", UUIDUtil.CODEC).orElseThrow());
		var transformed = ledger.occupancy(core.facility(), core.link().unit());
		assertEquals(first.specimen(), transformed.specimen());
		assertEquals(replacement.getUUID(), transformed.entity());
		assertFalse(ledger.releaseRoom(core.facility(), first));
		assertTrue(core.release(player, service));
		assertEquals(transformed.release(), ledger.occupancy(core.facility(), core.link().unit()));
		replacement.discard();
	}

	private static void checkWild(HeadlessTestServer server, ServerPlayer player, UUID facility) {
		var level = server.overworld();
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(SPECIES).orElseThrow();
		var mob = assertInstanceOf(Mob.class, type.create(level, EntitySpawnReason.COMMAND));
		mob.setPos(player.position().add(1, 0, 0));
		assertTrue(level.addFreshEntity(mob));
		assertTrue(WildClaims.reserve(player, facility, mob));
		assertFalse(WildClaims.reserve(player, facility, mob));
		mob.remove(Entity.RemovalReason.KILLED);
		server.tick(2);
		var shells = level.getEntitiesOfClass(EggShell.class, player.getBoundingBox().inflate(6));
		assertTrue(level.getEntitiesOfClass(Remains.class, player.getBoundingBox().inflate(6)).stream()
				.noneMatch(remains -> remains.snapshot().read("UUID", UUIDUtil.CODEC).filter(mob.getUUID()::equals).isPresent()));
		assertEquals(1, shells.size());
		var shell = shells.getFirst();
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FacilityBlocks.ENCAPSULATOR.get()));
		assertEquals(InteractionResult.SUCCESS, shell.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO));
		assertEquals(InteractionResult.FAIL, shell.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO));
		var tokens = new ArrayList<Intake.Egg>();
		for (var stack : player.getInventory()) if (stack.has(FacilityBlocks.TOKEN.get())) tokens.add(stack.get(FacilityBlocks.TOKEN.get()));
		assertEquals(1, tokens.size());
		assertEquals(SPECIES, tokens.getFirst().species());
		var intake = FacilityLedger.get(server).intake(player.getUUID(), facility);
		assertTrue(intake.consume(tokens.getFirst()));
		assertFalse(intake.consume(tokens.getFirst()));
	}

	private static UUID startArchive(HeadlessTestServer server, ServerPlayer player, UUID facility) {
		var level = server.overworld();
		var station = CORE.south(4);
		place(player, station, FacilityBlocks.ARCHIVE.get());
		var route = ChallengeRoute.create(level.dimension(), station, Direction.NORTH, Mode.TRACE);
		server.loadTickingChunk(route.end());
		var trace = new ItemStack(FacilityBlocks.TRACE.get(), 2);
		player.setItemInHand(InteractionHand.MAIN_HAND, trace);
		assertFalse(Challenges.archive(player, station, facility, Mode.MEMORY));
		assertFalse(Challenges.archive(player, station, facility, Mode.ORDEAL));
		assertFalse(Challenges.archive(player, station, UUID.randomUUID(), Mode.TRACE));
		assertEquals(2, trace.getCount());
		level.setBlockAndUpdate(route.start().pos().below(), Blocks.STONE.defaultBlockState());
		assertTrue(Challenges.archive(player, station, facility, Mode.TRACE));
		assertEquals(1, trace.getCount());
		assertFalse(Challenges.archive(player, station, facility, Mode.TRACE));
		assertEquals(1, trace.getCount());
		var mobs = level.getEntitiesOfClass(Sweeper.class, new AABB(station).inflate(10));
		assertFalse(mobs.isEmpty());
		return mobs.getFirst().challenge();
	}

	private static CompoundTag snapshot(ServerLevel level, Entity entity) {
		var report = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(report, level.registryAccess());
		entity.saveWithoutId(output);
		assertTrue(report.isEmpty());
		return output.buildResult();
	}

	private static Entity restore(ServerLevel level, EntityType<?> type, CompoundTag tag) {
		var entity = type.create(level, EntitySpawnReason.LOAD);
		assertNotNull(entity);
		var report = new ProblemReporter.Collector();
		entity.load(TagValueInput.create(report, level.registryAccess(), tag));
		assertTrue(report.isEmpty());
		return entity;
	}

	private static void checkSweeperReassembly(HeadlessTestServer server) {
		var level = server.overworld();
		var origin = Vec3.atBottomCenterOf(CORE.above(8));
		var original = assertInstanceOf(Sweeper.class, Sweeper.TYPE.get().create(level, EntitySpawnReason.COMMAND));
		original.setPos(origin);
		original.setNoGravity(true);
		assertTrue(level.addFreshEntity(original));
		var identity = original.getUUID();
		original.remove(Entity.RemovalReason.KILLED);
		var bodies = level.getEntitiesOfClass(Remains.class, original.getBoundingBox().inflate(2));
		assertEquals(1, bodies.size());
		var body = bodies.getFirst();
		body.setNoGravity(true);
		assertTrue(body.represents(Sweeper.TYPE.get()));
		var workers = new ArrayList<Sweeper>();
		for (int offset : new int[]{-1, 1}) {
			var worker = assertInstanceOf(Sweeper.class, Sweeper.TYPE.get().create(level, EntitySpawnReason.COMMAND));
			worker.setPos(origin.add(offset, 0, 0));
			worker.setNoGravity(true);
			worker.setBiomass(5);
			assertTrue(level.addFreshEntity(worker));
			workers.add(worker);
		}
		server.tick(16);
		assertNull(level.getEntity(identity));
		assertTrue(body.isAlive());
		server.tick(20);
		var revived = assertInstanceOf(Sweeper.class, level.getEntity(identity));
		assertTrue(body.isRemoved());
		assertEquals(2.5F, revived.getHealth());
		assertEquals(7.5F, workers.getFirst().biomass() + workers.getLast().biomass());
		assertEquals(3, level.getEntitiesOfClass(Sweeper.class, original.getBoundingBox().inflate(5)).size());
		workers.forEach(Entity::discard);
		revived.discard();
	}

	private static void checkResourceRecovery(HeadlessTestServer server) {
		var level = server.overworld();
		var target = assertInstanceOf(Mob.class, EntityType.COW.create(level, EntitySpawnReason.COMMAND));
		target.setNoAi(true);
		target.setNoGravity(true);
		target.setPos(Vec3.atBottomCenterOf(CORE.above(8)));
		assertTrue(level.addFreshEntity(target));
		float limit = target.getMaxHealth() * 0.5F;
		assertEquals(limit, CombatResources.balance(target, Resource.SPIRIT));
		assertEquals(limit, CombatResources.balance(target, Resource.SOUL));
		target.getAttribute(CombatAttributes.RATIONALITY_RECOVERY_DELAY).setBaseValue(0.25);
		target.getAttribute(CombatAttributes.RATIONALITY_RECOVERY_INTERVAL).setBaseValue(0.5);
		CombatResources.resolve(target, Map.of(Channel.SPIRIT, 3F));
		server.tick(4);
		assertEquals(limit - 3, CombatResources.balance(target, Resource.SPIRIT));
		server.tick(1);
		float recovered = limit - 3 + 1 + limit * 0.01F;
		assertEquals(recovered, CombatResources.balance(target, Resource.SPIRIT), 1e-5F);
		server.tick(9);
		assertEquals(recovered, CombatResources.balance(target, Resource.SPIRIT), 1e-5F);
		server.tick(1);
		assertEquals(recovered + 1 + limit * 0.01F, CombatResources.balance(target, Resource.SPIRIT), 1e-5F);
		target.discard();
	}

	private static void checkViolet(HeadlessTestServer server) {
		var level = server.overworld();
		var fruit = Violet.FRUIT.get().create(level, EntitySpawnReason.COMMAND);
		var shrine = Violet.SHRINE.get().create(level, EntitySpawnReason.COMMAND);
		assertNotNull(fruit);
		assertNotNull(shrine);
		assertFalse(shrine.acceptsConductorControl());
		assertTrue(fruit.isNaturalCombatAlly(shrine));
		assertEquals(350, shrine.getMaxHealth());
		assertEquals(190, fruit.getMaxHealth());
		for (var type : List.of(Violet.FRUIT, Violet.SHRINE)) {
			var egg = BuiltInRegistries.ITEM.getOptional(type.getId().withSuffix("_spawn_egg")).orElseThrow();
			var stack = new ItemStack(egg);
			assertSame(type.get(), SpawnEggItem.getType(stack));
			assertEquals(type == Violet.FRUIT ? Grade.TETH : Grade.HE, DangerRating.get(stack).orElseThrow());
		}
		var position = Vec3.atBottomCenterOf(CORE.above(6));
		fruit.setNoGravity(true);
		fruit.setPos(position);
		assertTrue(level.addFreshEntity(fruit));
		assertEquals(Grade.TETH, DangerRating.get(fruit).orElseThrow());
		var target = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
		assertNotNull(target);
		target.setNoAi(true);
		target.setNoGravity(true);
		target.setPos(position.add(3, 0, 0));
		assertTrue(level.addFreshEntity(target));
		var melee = Identifier.parse("lobecorp:fruit_attack");
		var barrage = Identifier.parse("lobecorp:fruit_bullets");
		assertEquals(100, EntitySkillCooldownClock.remaining(fruit, barrage));
		assertTrue(fruit.addEffect(new MobEffectInstance(Stun.EFFECT, 40, 2)));
		assertFalse(fruit.commandSkill(melee, target));
		server.tick(3);
		assertFalse(fruit.isNoAi());
		assertEquals(100, EntitySkillCooldownClock.remaining(fruit, barrage));
		assertTrue(fruit.removeEffect(Stun.EFFECT));
		assertFalse(fruit.commandSkill(melee, shrine));
		assertFalse(fruit.commandSkill(barrage, target));
		assertTrue(fruit.commandSkill(melee, target));
		assertFalse(fruit.commandSkill(melee, target));
		server.tick(16);
		assertTrue(target.getHealth() < target.getMaxHealth());
		long meleeTicks = EntitySkillCooldownClock.remaining(fruit, melee);
		long barrageTicks = EntitySkillCooldownClock.remaining(fruit, barrage);
		assertTrue(meleeTicks > 0 && meleeTicks < 35);
		assertTrue(barrageTicks > 0 && barrageTicks < 100);
		var saved = snapshot(level, fruit);
		fruit.discard();
		saved.putInt("AttacksRemaining", 0);
		var restored = assertInstanceOf(Violet.class, restore(level, Violet.FRUIT.get(), saved));
		assertEquals(Grade.TETH, DangerRating.get(restored).orElseThrow());
		assertTrue(level.addFreshEntity(restored));
		assertEquals(meleeTicks, EntitySkillCooldownClock.remaining(restored, melee));
		assertEquals(barrageTicks, EntitySkillCooldownClock.remaining(restored, barrage));
		var burst = Identifier.parse("lobecorp:fruit_self_destruct");
		assertTrue(restored.commandSkill(burst, restored));
		assertTrue(restored.hurtServer(level, target.damageSources().mobAttack(target), 40));
		assertEquals(3, snapshot(level, restored).getIntOr("AttacksRemaining", -1));
		assertFalse(restored.commandSkill(burst, restored));
		var space = VirtualSpace.of(level);
		int initial = space.size();
		FruitFlight.scatter(level, restored, target);
		assertTrue(space.size() - initial >= 5 && space.size() - initial <= 7);
		restored.discard();
		target.discard();
		server.tick(1);
		assertEquals(initial, space.size());
		checkShrineDanger(level, shrine, position);
	}

	private static void checkShrineDanger(ServerLevel level, Violet shrine, Vec3 position) {
		shrine.setPos(position);
		var legacy = restore(level, Violet.SHRINE.get(), snapshot(level, shrine));
		NeoForge.EVENT_BUS.post(new EntityJoinLevelEvent(legacy, level, true));
		assertTrue(DangerRating.get(legacy).isEmpty());
		assertFalse(snapshot(level, legacy).getCompoundOrEmpty(AttachmentHolder.ATTACHMENTS_NBT_KEY)
				.contains("lobecorp:danger_level"));

		assertTrue(level.addFreshEntity(shrine));
		assertEquals(Grade.HE, DangerRating.get(shrine).orElseThrow());
		var saved = snapshot(level, shrine);
		shrine.discard();
		var state = dangerState(saved);
		assertTrue(state.getBooleanOr("initialized", false));
		assertEquals("he", state.getStringOr("level", ""));
		state.putString("level", "waw");
		var overridden = restore(level, Violet.SHRINE.get(), saved);
		assertTrue(level.addFreshEntity(overridden));
		assertEquals(Grade.WAW, DangerRating.get(overridden).orElseThrow());
		overridden.discard();
		state.remove("level");
		var cleared = restore(level, Violet.SHRINE.get(), saved);
		assertTrue(level.addFreshEntity(cleared));
		assertTrue(DangerRating.get(cleared).isEmpty());
		assertEquals(state, dangerState(snapshot(level, cleared)));
		cleared.discard();
	}

	private static CompoundTag dangerState(CompoundTag saved) {
		return saved.getCompound(AttachmentHolder.ATTACHMENTS_NBT_KEY).orElseThrow()
				.getCompound("lobecorp:danger_level").orElseThrow().getCompound("state").orElseThrow();
	}

	private static void checkLegacyProxy(ServerLevel level) {
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.parse("lobecorp:stand_in_abnormality")).orElseThrow();
		var original = assertInstanceOf(Mob.class, type.create(level, EntitySpawnReason.COMMAND));
		var saved = snapshot(level, original);
		saved.putString("definition", SPECIES.toString());
		var restored = restore(level, type, saved);
		assertNotEquals(original.getDisplayName(), restored.getDisplayName());
		assertEquals(SPECIES.toString(), snapshot(level, restored).getStringOr("definition", ""));
	}

	private static void checkQueen(HeadlessTestServer server) {
		var level = server.overworld();
		checkLegacyProxy(level);
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.parse("lobecorp:the_queen_of_hatred")).orElseThrow();
		var queen = assertInstanceOf(Mob.class, type.create(level, EntitySpawnReason.COMMAND));
		queen.setPos(Vec3.atBottomCenterOf(CORE.north(3)));
		assertTrue(level.addFreshEntity(queen));
		var target = assertInstanceOf(Mob.class, EntityType.COW.create(level, EntitySpawnReason.COMMAND));
		target.setNoAi(true);
		target.setNoGravity(true);
		target.setPos(queen.position().add(4, 3, 0));
		assertTrue(level.addFreshEntity(target));
		queen.setTarget(target);
		server.tick(5);
		assertTrue(queen.getDeltaMovement().y > 0, "Queen should ascend toward the elevated target");
		queen.setTarget(null);
		target.discard();
		server.tick(6);
		assertFalse(queen.isNoGravity());
		assertTrue(queen.getDeltaMovement().y <= 0, "No flight after target removal");
		queen.setNoGravity(true);
		var caster = assertInstanceOf(CommandSkills.class, queen);
		assertTrue(caster.commandSkill(Identifier.parse("lobecorp:the_queen_of_hatred_spin"), queen));
		server.tick(16);
		var homing = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.parse("lobecorp:magic_homing_star")).orElseThrow();
		var stars = level.getEntities(queen, queen.getBoundingBox().inflate(6), entity -> entity.getType() == homing);
		assertEquals(8, stars.size());
		var saved = snapshot(level, stars.getFirst());
		var copy = snapshot(level, restore(level, homing, saved));
		assertEquals(saved.get("StarSize"), copy.get("StarSize"));
		assertEquals(saved.get("StarVariant"), copy.get("StarVariant"));
		assertEquals(saved.get("StarAge"), copy.get("StarAge"));
		stars.forEach(Entity::discard);
		server.tick(25);
		checkQueenPillar(server, queen, caster);
		var guard = Identifier.parse("lobecorp:the_queen_of_hatred_damage_reduction");
		var helix = Identifier.parse("lobecorp:the_queen_of_hatred_helix_beam");
		assertFalse(caster.commandSkill(helix, queen));
		assertTrue(caster.commandSkill(guard, queen));
		server.tick(21);
		var reduction = BuiltInRegistries.MOB_EFFECT.get(Identifier.parse("lobecorp:queen_damage_reduction")).orElseThrow();
		assertTrue(queen.hasEffect(reduction));
		assertEquals(0.5D, queen.getAttributeValue(CombatAttributes.DAMAGE_TAKEN));
		assertFalse(caster.commandSkill(guard, queen));
		assertTrue(queen.hurtServer(level, queen.damageSources().generic(), 10000));
		assertTrue(queen.isAlive());
		assertTrue(CommandSkills.available(queen).stream().anyMatch(offer -> offer.id().equals(helix)));
		server.tick(41);
		assertTrue(queen.hurtServer(level, queen.damageSources().generic(), 10000));
		assertEquals(4, CommandSkills.available(queen).size());
		assertFalse(caster.commandSkill(guard, queen));
		queen.discard();
		checkQueenStarfall(server, type);
	}

	private static void checkQueenStarfall(HeadlessTestServer server, EntityType<?> type) {
		var level = server.overworld();
		var queen = assertInstanceOf(Mob.class, type.create(level, EntitySpawnReason.COMMAND));
		queen.setPos(Vec3.atBottomCenterOf(CORE.west(2)));
		queen.setNoGravity(true);
		assertTrue(level.addFreshEntity(queen));
		var caster = assertInstanceOf(CommandSkills.class, queen);
		var starfall = Identifier.parse("lobecorp:the_queen_of_hatred_starfall");
		var mark = Identifier.parse("lobecorp:the_queen_of_hatred_mark");
		var destination = CORE.east(5);
		var center = Vec3.atBottomCenterOf(destination);
		var support = level.getBlockState(destination.below());
		level.setBlockAndUpdate(destination.below(), Blocks.STONE.defaultBlockState());
		var space = VirtualSpace.of(level);
		int initial = space.size();
		assertEquals(0, caster.commandPositionRange(mark));
		assertFalse(caster.commandSkillAt(mark, center));
		assertEquals(20, caster.commandPositionRange(starfall));
		assertTrue(caster.commandSkillAt(starfall, center));
		assertEquals(900, EntitySkillCooldownClock.remaining(queen, starfall));
		server.tick(19);
		assertEquals(initial, space.size());
		server.tick(1);
		assertEquals(initial + 1, space.size());
		var stars = level.getEntitiesOfClass(Projectile.class, new AABB(center.add(-3, 11, -3), center.add(3, 19, 3)),
				projectile -> projectile.getOwner() == queen);
		assertEquals(1, stars.size());
		var offset = stars.getFirst().position().subtract(center);
		assertTrue(offset.horizontalDistanceSqr() <= 2.5 * 2.5 && offset.y >= 12 && offset.y <= 18);
		queen.discard();
		server.tick(1);
		assertEquals(initial, space.size());
		assertTrue(stars.getFirst().isRemoved());
		level.setBlockAndUpdate(destination.below(), support);
	}

	private static void checkQueenPillar(HeadlessTestServer server, Mob queen, CommandSkills caster) {
		var level = server.overworld();
		var pillar = Identifier.parse("lobecorp:the_queen_of_hatred_pillar_of_light");
		var mark = queen.position().add(6, 0, 0);
		var target = assertInstanceOf(Mob.class, EntityType.COW.create(level, EntitySpawnReason.COMMAND));
		target.setNoAi(true);
		target.setNoGravity(true);
		target.setPos(mark);
		assertTrue(level.addFreshEntity(target));
		assertTrue(caster.commandSkill(pillar, target));
		server.tick(16);
		target.setPos(mark.add(0, 0, 4));
		var replacement = assertInstanceOf(Mob.class, EntityType.COW.create(level, EntitySpawnReason.COMMAND));
		replacement.setNoAi(true);
		replacement.setNoGravity(true);
		replacement.setPos(mark);
		assertTrue(level.addFreshEntity(replacement));
		server.tick(5);
		assertEquals(target.getMaxHealth(), target.getHealth());
		assertTrue(replacement.getHealth() < replacement.getMaxHealth());
		target.discard();
		replacement.discard();
		server.tick(10);
		long remaining = EntitySkillCooldownClock.remaining(queen, pillar);
		assertTrue(remaining >= 157 && remaining <= 160, "Pillar hit cooldown: " + remaining);
	}

	private static void checkShieldPools(ServerLevel level) {
		var subject = assertInstanceOf(Mob.class, EntityType.COW.create(level, EntitySpawnReason.COMMAND));
		subject.getAttribute(CombatAttributes.MAX_RATIONALITY).setBaseValue(20);
		subject.getAttribute(CombatAttributes.MAX_SOUL).setBaseValue(20);
		subject.getAttribute(CombatAttributes.SOUL).setBaseValue(1);
		subject.getAttribute(CombatAttributes.SPIRIT).setBaseValue(1);
		subject.getAttribute(CombatAttributes.PHYSICAL).setBaseValue(1);
		assertTrue(subject.addEffect(new MobEffectInstance(CombatShields.effect(Channel.PHYSICS), 80)));
		assertEquals(0, CombatResources.resolve(subject, Map.of(Channel.PHYSICS, 4F)));
		assertEquals(6, CombatShields.remaining(subject, Channel.PHYSICS));
		assertEquals(3, CombatResources.resolve(subject, Map.of(Channel.PHYSICS, 9F)));
		assertFalse(subject.hasEffect(CombatShields.effect(Channel.PHYSICS)));
		assertTrue(subject.addEffect(new MobEffectInstance(CombatShields.effect(Channel.EROSION), 80)));
		assertTrue(subject.addEffect(new MobEffectInstance(CombatShields.effect(Channel.SPIRIT), 80, 1)));
		assertFalse(subject.hasEffect(CombatShields.effect(Channel.EROSION)));
		assertEquals(0, CombatResources.resolve(subject, Map.of(Channel.SPIRIT, 60F)));
		assertEquals(-20, subject.getPersistentData().getFloatOr("containment:rationality", 0));
		assertEquals(-20, CombatResources.balance(subject, Resource.SPIRIT));
		assertEquals(0, CombatResources.fraction(subject, Resource.SPIRIT));
		assertTrue(subject.getData(CombatAttachments.BREAK).getBooleanOr("panic_broken", false));
		CombatResources.restore(subject, Resource.SPIRIT, 20);
		assertFalse(subject.getData(CombatAttachments.BREAK).getBooleanOr("panic_broken", true));
		float fullHealth = subject.getMaxHealth();
		float overflow = CombatResources.resolve(subject, Map.of(Channel.THE_SOUL, 25F));
		assertEquals(fullHealth * 0.9F, subject.getMaxHealth(), 0.0001F);
		assertEquals(subject.getMaxHealth() / 4, overflow);
		assertTrue(subject.getData(CombatAttachments.BREAK).getBooleanOr("soul_broken", false));
		CombatResources.restore(subject, Resource.SOUL, 20);
		assertFalse(subject.getData(CombatAttachments.BREAK).getBooleanOr("soul_broken", true));
		assertEquals(fullHealth, subject.getMaxHealth());
	}

	private static void checkWarp(HeadlessTestServer server) {
		var city = server.getLevel(Backstreets.MIDNIGHT);
		assertNotNull(city);
		var actor = server.createPlayer("Traveler");
		var origin = Vec3.atBottomCenterOf(CORE.above(8));
		actor.setPos(origin);
		var item = Backstreets.FIXED.get();
		var stack = new ItemStack(item);
		actor.setItemInHand(InteractionHand.MAIN_HAND, stack);
		assertEquals(InteractionResult.FAIL, item.use(actor.level(), actor, InteractionHand.MAIN_HAND));
		var fuel = new ItemStack(Backstreets.CAN.get(), 2);
		actor.getInventory().setItem(2, fuel);
		assertEquals(84, fuel.getUseDuration(actor));
		assertEquals(100, stack.getUseDuration(actor));
		assertEquals(InteractionResult.CONSUME, item.use(actor.level(), actor, InteractionHand.MAIN_HAND));
		actor.setPos(origin.add(1, 0, 0));
		item.onUseTick(actor.level(), actor, stack, 90);
		assertFalse(actor.isUsingItem());
		assertEquals(2, fuel.getCount());
		actor.setPos(origin);
		for (var expected : List.of(city, server.overworld())) {
			assertEquals(InteractionResult.CONSUME, item.use(actor.level(), actor, InteractionHand.MAIN_HAND));
			item.finishUsingItem(stack, actor.level(), actor);
			actor.stopUsingItem();
			assertSame(expected, actor.level());
			var data = WarpAnchor.read(stack).orElseThrow();
			assertFalse(data.editable());
			assertEquals(expected == city, data.returnPoint().isPresent());
			assertTrue(data.origin().isEmpty());
		}
		assertEquals(origin, actor.position());
		assertTrue(fuel.isEmpty());
	}

	private static void checkDrops(ServerLevel level, Mob subject) {
		var drops = new ArrayList<ItemEntity>();
		var event = new LivingDropsEvent(subject, subject.damageSources().generic(), drops, false);
		FacilityDrops.add(event, level, Optional.empty(), 2);
		assertEquals(1, drops.size());
		assertTrue(drops.getFirst().getItem().is(FacilityBlocks.ECHO.get()));
		assertEquals(2, drops.getFirst().getItem().getCount());
		drops.clear();
		var table = ResourceKey.create(Registries.LOOT_TABLE, Identifier.withDefaultNamespace("entities/chicken"));
		FacilityDrops.add(event, level, Optional.of(table), 2);
		assertTrue(drops.stream().anyMatch(drop -> drop.getItem().is(Items.CHICKEN)));
		assertFalse(drops.stream().anyMatch(drop -> drop.getItem().is(FacilityBlocks.ECHO.get())));
		drops.clear();
		FacilityDrops.add(event, level, Optional.of(ResourceKey.create(Registries.LOOT_TABLE,
				Identifier.parse("missing:entities/bonus"))), 2);
		assertTrue(drops.isEmpty());
	}

	private static Mob prepareSubject(ServerLevel level) {
		var subject = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
		assertNotNull(subject);
		subject.setNoAi(true);
		subject.setNoGravity(true);
		subject.setPos(Vec3.atBottomCenterOf(CORE.west(2)));
		subject.getAttribute(CombatAttributes.MAX_RATIONALITY).setBaseValue(20);
		subject.getAttribute(CombatAttributes.DAMAGE_TAKEN).setBaseValue(0.5);
		subject.setData(CombatAttachments.RESOURCES, new CombatAttachments.Balances(5, 4, 10, 10));
		subject.setData(CombatAttachments.RECOVERY, 900L);
		subject.getData(CombatAttachments.BREAK).putBoolean("panic_broken", true);
		subject.getData(CombatAttachments.BREAK).putBoolean("soul_broken", true);
		subject.getData(CombatAttachments.BREAK).putString("panic_type", "example:custom");
		assertTrue(level.addFreshEntity(subject));
		assertTrue(subject.addEffect(new MobEffectInstance(CombatShields.effect(Channel.PHYSICS), 1200)));
		assertEquals(0.55, subject.getAttributeValue(CombatAttributes.DAMAGE_TAKEN), 0.00001);
		assertEquals(0F, CombatResources.resolve(subject, Map.of(Channel.PHYSICS, 4F)));
		assertEquals(0F, CombatResources.resolve(subject, Map.of(Channel.SPIRIT, 3F)));
		assertFalse(subject.getData(CombatAttachments.BREAK).getBooleanOr("panic_broken", true));
		return subject;
	}

	private static void checkVisual(ServerLevel level, Remains snapshot) {
		var receiver = Remains.TYPE.get().create(level, EntitySpawnReason.LOAD);
		assertNotNull(receiver);
		var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
		try {
			snapshot.writeSpawnData(buffer);
			receiver.readSpawnData(buffer);
			assertFalse(buffer.isReadable());
			assertNotNull(receiver.visual());
			assertEquals(EntityType.COW, receiver.visual().getType());
			assertTrue(receiver.snapshot().isEmpty());
		} finally {
			buffer.release();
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
