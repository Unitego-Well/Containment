package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class SpecimenIntake {
	private static final String SUPPRESSION_LOOT = "containment:suppression_loot";

	static Optional<Identifier> supported(FacilityService service, LivingEntity subject) {
		return SpecimenIdentity.resolve(subject).filter(id -> service.program(id).isPresent() || service.tool(id).isPresent());
	}

	static UUID specimenId(LivingEntity subject) {
		var data = subject.getPersistentData();
		if (data.contains("containment:specimen")) {
			var current = data.read("containment:specimen", UUIDUtil.CODEC).orElse(null);
			return current != null && CoreRecovery.matchesLegacyMarker(data, current) ? current : null;
		}
		if (data.contains(CoreRecovery.LEGACY_SPECIMEN)) return data.read(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC).orElse(null);
		return subject.getUUID();
	}

	private static Optional<EntityType<?>> summonable(Identifier id) {
		return BuiltInRegistries.ENTITY_TYPE.getOptional(id).filter(type -> type != EntityType.PLAYER
				&& type != Employees.TYPE.get() && type.canSummon());
	}

	static List<Identifier> candidates(MinecraftServer server) {
		return Stream.concat(WorkPrograms.current(server).species().stream(), ToolPrograms.current(server).species().stream())
				.filter(id -> summonable(id).isPresent()).distinct().sorted().toList();
	}

	static boolean extract(ServerPlayer actor, UUID account) {
		var server = actor.level().getServer();
		if (actor.getInventory().getFreeSlot() < 0) return false;
		var pool = new ArrayList<>(candidates(server));
		int count = Math.min(3, pool.size());
		for (int index = 0; index < count; index++) Collections.swap(pool, index, index + actor.getRandom().nextInt(pool.size() - index));
		return FacilityLedger.get(server).extract(actor.getUUID(), account, pool.subList(0, count), FacilitySettings.get(server).extractEnergy());
	}

	record Payment(int slot, Map<Integer, Integer> materials) {}
	static Payment payment(Inventory inventory, Item material, int count) {
		var costs = new HashMap<Integer, Integer>();
		int destination = -1;
		for (int index = 0; index < Inventory.INVENTORY_SIZE; index++) {
			var stack = inventory.getItem(index);
			if (destination < 0 && stack.isEmpty()) destination = index;
			if (count > 0 && stack.is(material)) {
				int take = Math.min(count, stack.getCount());
				costs.put(index, take);
				if (destination < 0 && take == stack.getCount()) destination = index;
				count -= take;
			}
		}
		return destination >= 0 && count == 0 ? new Payment(destination, costs) : null;
	}

	static boolean deliver(ServerPlayer actor, UUID account, Identifier choice, long revision, Item cost, int amount) {
		var server = actor.level().getServer();
		var ledger = FacilityLedger.get(server);
		var intake = ledger.intake(actor.getUUID(), account);
		var inventory = actor.getInventory();
		var payment = payment(inventory, cost, amount);
		if (intake == null || payment == null) return false;
		var pool = candidates(server);
		if (pool.isEmpty() || choice != null && !pool.contains(choice)) return false;
		var species = choice == null ? pool.get(actor.getRandom().nextInt(pool.size())) : choice;
		return deliver(inventory, ledger, payment, species, () -> intake.issue(species, revision));
	}

	static boolean approveVisit(ServerPlayer actor, UUID account, UUID expected) {
		var ledger = FacilityLedger.get(actor.level().getServer());
		var visit = ledger.visit(actor.getUUID(), account);
		if (visit == null || !visit.id().equals(expected)) return false;
		var inventory = actor.getInventory();
		var payment = payment(inventory, Items.AIR, 0);
		return payment != null && deliver(inventory, ledger, payment, visit.species(), () -> ledger.approveVisit(actor, account, visit));
	}

	private static boolean deliver(Inventory inventory, FacilityLedger ledger, Payment payment, Identifier species, Supplier<Intake.Egg> issue) {
		var stack = new ItemStack(FacilityBlocks.EGG.get());
		stack.set(DataComponents.CUSTOM_NAME, StationDialogs.text("egg", species.toString()));
		var egg = issue.get();
		if (egg == null) return false;
		stack.set(FacilityBlocks.TOKEN.get(), egg);
		payment.materials.forEach(inventory::removeItem);
		inventory.setItem(payment.slot, stack);
		inventory.setChanged();
		ledger.setDirty();
		return true;
	}

	static boolean seal(ServerPlayer actor, StationNode node) {
		if (!node.accessible(actor) || node.claim() == null || node.facility() == null) return false;
		var level = actor.level();
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		var intake = ledger.intake(actor.getUUID(), node.facility());
		int slot = actor.getInventory().getFreeSlot();
		if (slot < 0 || intake == null || ledger.active(actor.getUUID(), node.facility())) return false;
		var room = FacilityRoom.scan(level, node);
		if (room == null || room.open()) return false;
		var subject = node.claim().inRoom(level, room);
		if (subject == null || subject.isPassenger() || subject.isVehicle()) return false;
		var identity = specimenId(subject);
		var occupied = ledger.occupancy(node.facility(), node.link().unit());
		if (identity == null || occupied == null || occupied.vacant() || !occupied.core().equals(node.link())
				|| occupied.revision() != node.version() || !occupied.specimen().equals(identity)
				|| !occupied.entity().equals(subject.getUUID())) return false;
		long now = level.getGameTime();
		if (subject.getPersistentData().getLongOr("containment:relocate", 0) > now || intake.migrationDeadline(identity, 0) > now) return false;
		var report = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(report, level.registryAccess());
		if (subject instanceof SpecimenIdentity) {
			if (!subject.save(output)) return false;
		} else {
			subject.saveWithoutId(output);
		}
		if (!report.isEmpty()) return false;
		var stack = new ItemStack(FacilityBlocks.EGG.get());
		var species = node.claim().species();
		long deadline = now + FacilitySettings.get(server).relocationCooldown();
		var egg = intake.seal(species, identity, node.version(), output.buildResult(), deadline);
		if (egg == null) return false;
		stack.set(FacilityBlocks.TOKEN.get(), egg);
		stack.set(DataComponents.CUSTOM_NAME, StationDialogs.text("egg", species.toString()));
		if (!node.release(actor, FacilityService.find(server).orElseThrow())) {
			intake.consume(egg);
			intake.finish(egg);
			return false;
		}
		subject.discard();
		actor.getInventory().setItem(slot, stack);
		actor.getInventory().setChanged();
		ledger.setDirty();
		return true;
	}

	static boolean place(ServerPlayer actor, StationNode node, ItemStack stack) {
		if (!node.accessible(actor) || node.kind() != StationBlock.Kind.CORE || node.claim() != null || node.recovering()
				|| node.facility() == null || !stack.is(FacilityBlocks.EGG.get())) return false;
		var egg = stack.get(FacilityBlocks.TOKEN.get());
		if (egg == null) return false;
		var level = actor.level();
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		var intake = ledger.issuer(actor.getUUID(), node.facility(), node.link(), egg);
		if (intake == null || !intake.consume(egg)) return false;
		boolean placed = false;
		try {
			var room = FacilityRoom.scan(level, node);
			if (room == null || room.open()) return false;
			var service = FacilityService.find(server).orElseThrow();
			if (service.program(egg.species()).isEmpty() && service.tool(egg.species()).isEmpty()) return false;
			if (!occupants(level, room, service).isEmpty()) return false;

			var saved = intake.snapshot(egg);
			var specimen = restore(level, egg, saved);
			if (specimen == null) return false;
			if (egg.relocated()) {
				long deadline = intake.migrationDeadline(egg.specimen(), -1);
				// 旧独立版快照未保存封存时刻，沿用其放置时起算的行为。
				if (deadline < 0 && saved != null) deadline = level.getGameTime() + FacilitySettings.get(server).relocationCooldown();
				if (deadline >= 0) specimen.getPersistentData().putLong("containment:relocate", deadline);
			}
			placed = spawn(level, node, service, room, specimen, egg.version());
			if (!placed) return false;
			intake.finish(egg);
			stack.shrink(1);
			ledger.setDirty();
			return true;
		} finally {
			if (!placed) intake.restore(egg);
		}
	}

	static List<LivingEntity> occupants(ServerLevel level, FacilityRoom room, FacilityService service) {
		return level.getEntitiesOfClass(LivingEntity.class, room.bounds(), subject -> subject.isAlive()
				&& room.inside(subject.blockPosition()) && supported(service, subject).isPresent());
	}

	private static LivingEntity restore(ServerLevel level, Intake.Egg egg, CompoundTag saved) {
		// Older dedicated snapshots used saveWithoutId. Shared snapshots retain the actual factory ID.
		var typeId = saved != null && saved.contains("id") ? saved.read("id", Identifier.CODEC).orElse(null) : egg.species();
		if (typeId == null) return null;
		var type = summonable(typeId).orElse(null);
		if (type == null || !(type.create(level, EntitySpawnReason.COMMAND) instanceof LivingEntity specimen)) return null;
		if (saved == null) {
			specimen.getPersistentData().store("containment:specimen", UUIDUtil.CODEC, egg.specimen());
		} else {
			if (!typeId.equals(egg.species()) && !(specimen instanceof SpecimenIdentity)) return null;
			var report = new ProblemReporter.Collector();
			specimen.load(TagValueInput.create(report, level.registryAccess(), saved.copy()));
			var data = specimen.getPersistentData();
			if (!report.isEmpty() || !specimen.isAlive() || !egg.specimen().equals(specimenId(specimen))) return null;
			data.store("containment:specimen", UUIDUtil.CODEC, egg.specimen());
		}
		return SpecimenIdentity.matches(specimen, egg.species()) ? specimen : null;
	}


	static void recover(ServerLevel level, StationNode node, LegacyFacilities.Recovery pending) {
		if (pending.relocating() && pending.entity().isEmpty()) return;
		var service = FacilityService.find(level.getServer()).orElseThrow();
		var species = pending.species();
		if (service.program(species).isEmpty() && service.tool(species).isEmpty()) return;
		var room = FacilityRoom.scan(level, node);
		if (room == null || room.open() || !room.loaded(level)) return;
		var occupants = occupants(level, room, service);
		if (pending.entity().isPresent()) {
			if (occupants.size() != 1) return;
			var subject = occupants.getFirst();
			if (!subject.getUUID().equals(pending.entity().get()) || !SpecimenIdentity.matches(subject, species)) return;
			var data = subject.getPersistentData();
			if (data.getLongOr("containment:version", 0) > node.version()
					|| data.contains("containment:core") && data.read("containment:core", StationNode.Link.CODEC).filter(node.link()::equals).isEmpty()
					|| !CoreRecovery.matchesLegacyMarker(data, pending.specimen())) return;
			var existing = data.read("containment:specimen", UUIDUtil.CODEC);
			if (data.contains("containment:specimen") && existing.filter(pending.specimen()::equals).isEmpty()) return;
			data.store("containment:specimen", UUIDUtil.CODEC, pending.specimen());
			if (!node.assign(subject, service, node.version()) && existing.isEmpty()) data.remove("containment:specimen");
		} else if (occupants.isEmpty()) {
			var type = summonable(species).orElse(null);
			if (type != null && type.create(level, EntitySpawnReason.COMMAND) instanceof LivingEntity subject
					&& SpecimenIdentity.matches(subject, species)) {
				subject.setUUID(pending.specimen());
				spawn(level, node, service, room, subject, node.version());
			}
		}
	}

	private static boolean spawn(ServerLevel level, StationNode node, FacilityService service, FacilityRoom room, LivingEntity specimen, long version) {
		var bounds = room.bounds();
		for (var position : BlockPos.betweenClosed(BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ),
				BlockPos.containing(bounds.maxX - 1, bounds.maxY - 1, bounds.maxZ - 1))) {
			if (!room.inside(position) || room.inside(position.below())) continue;
			specimen.absSnapTo(position.getX() + 0.5, position.getY(), position.getZ() + 0.5, 0, 0);
			if (!level.noCollision(specimen)) continue;
			if (!level.addFreshEntity(specimen)) break;
			if (node.assign(specimen, service, version)) return true;
			break;
		}
		specimen.discard();
		return false;
	}

	static void drops(LivingDropsEvent event) {
		var subject = event.getEntity();
		if (!(subject.level() instanceof ServerLevel level)) return;
		var data = subject.getPersistentData();
		if (data.getBooleanOr(SUPPRESSION_LOOT, false)
				|| !data.getBooleanOr("containment:breached", false) && !data.contains(CoreRecovery.LEGACY_SPECIMEN)) return;
		var rules = FacilitySettings.get(level.getServer());
		if (rules.lootTable().isEmpty() || !WildClaims.canReward(level, subject)) return;
		data.putBoolean(SUPPRESSION_LOOT, true);
		FacilityDrops.add(event, level, rules.lootTable(), 0);
	}

	static void rewardSuppression(ServerLevel level, LivingEntity subject) {
		var data = subject.getPersistentData();
		data.remove("containment:breached");
		var rules = FacilitySettings.get(level.getServer());
		if (!data.getBooleanOr(SUPPRESSION_LOOT, false) && rules.lootTable().isEmpty() && rules.echoShards() > 0) {
			subject.spawnAtLocation(level, new ItemStack(FacilityBlocks.ECHO.get(), rules.echoShards()));
		}
	}
}
