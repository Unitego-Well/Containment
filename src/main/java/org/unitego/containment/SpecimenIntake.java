package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import org.unitego.seedoflight.api.containment.FacilityService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

final class SpecimenIntake {
	static List<Identifier> candidates(MinecraftServer server) {
		return Stream.concat(WorkPrograms.current(server).species().stream(), ToolPrograms.current(server).species().stream())
				.filter(id -> BuiltInRegistries.ENTITY_TYPE.getOptional(id).filter(type -> type != EntityType.PLAYER
						&& type != Employees.TYPE.get() && type.canSummon()).isPresent()).distinct().sorted().toList();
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
		var stack = new ItemStack(FacilityBlocks.EGG.get());
		stack.set(DataComponents.CUSTOM_NAME, StationDialogs.text("egg", species.toString()));
		var egg = intake.issue(species, revision);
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
		if (room == null || room.open() || !node.claim().present(level, room)) return false;
		var subject = (LivingEntity) level.getEntity(node.claim().entity());
		if (subject.isPassenger() || subject.isVehicle() || subject.getPersistentData().getLongOr("containment:relocate", 0) > level.getGameTime()) return false;
		var report = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(report, level.registryAccess());
		subject.saveWithoutId(output);
		if (!report.isEmpty()) return false;
		var stack = new ItemStack(FacilityBlocks.EGG.get());
		var species = node.claim().species();
		var identity = subject.getPersistentData().read("containment:specimen", UUIDUtil.CODEC).orElse(subject.getUUID());
		var egg = intake.seal(species, identity, node.version(), output.buildResult());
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
		if (!node.accessible(actor) || node.claim() != null || node.recovering() || node.facility() == null) return false;
		var egg = stack.get(FacilityBlocks.TOKEN.get());
		if (egg == null || egg.origin().filter(origin -> !origin.equals(node.link().position())).isPresent()
				|| egg.unit().filter(id -> !id.equals(node.link().unit())).isPresent()) return false;
		var level = actor.level();
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		var intake = ledger.intake(actor.getUUID(), node.facility());
		if (intake == null || !intake.consume(egg)) return false;
		boolean placed = false;
		try {
			var room = FacilityRoom.scan(level, node);
			if (room == null || room.open() || !candidates(server).contains(egg.species())) return false;
			var service = FacilityService.find(server).orElseThrow();
			if (!level.getEntitiesOfClass(LivingEntity.class, room.bounds(), living -> {
				var key = BuiltInRegistries.ENTITY_TYPE.getKey(living.getType());
				return living.isAlive() && room.inside(living.blockPosition()) && (service.program(key).isPresent() || service.tool(key).isPresent());
			}).isEmpty()) return false;
			var type = BuiltInRegistries.ENTITY_TYPE.getOptional(egg.species()).orElseThrow();
			if (!(type.create(level, EntitySpawnReason.COMMAND) instanceof LivingEntity specimen)) return false;
			var saved = intake.snapshot(egg);
			if (saved != null) {
				var report = new ProblemReporter.Collector();
				specimen.load(TagValueInput.create(report, level.registryAccess(), saved.copy()));
				var identity = specimen.getPersistentData().read("containment:specimen", UUIDUtil.CODEC).orElse(specimen.getUUID());
				if (!report.isEmpty() || !specimen.isAlive() || !egg.specimen().equals(identity) && !egg.specimen().equals(specimen.getUUID())) return false;
				specimen.getPersistentData().putLong("containment:relocate", level.getGameTime() + FacilitySettings.get(server).relocationCooldown());
			}
			if (saved == null) specimen.getPersistentData().store("containment:specimen", UUIDUtil.CODEC, egg.specimen());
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

	static void recover(ServerLevel level, StationNode node, LegacyFacilities.Recovery pending) {
		var service = FacilityService.find(level.getServer()).orElseThrow();
		var species = pending.species();
		if (service.program(species).isEmpty() && service.tool(species).isEmpty()) return;
		var room = FacilityRoom.scan(level, node);
		if (room == null || room.open() || !room.loaded(level)) return;
		var occupants = level.getEntitiesOfClass(LivingEntity.class, room.bounds(), entity -> {
			var id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
			return entity.isAlive() && room.inside(entity.blockPosition()) && (service.program(id).isPresent() || service.tool(id).isPresent());
		});
		if (pending.entity().isPresent()) {
			if (occupants.size() != 1) return;
			var subject = occupants.getFirst();
			if (!subject.getUUID().equals(pending.entity().get()) || !species.equals(BuiltInRegistries.ENTITY_TYPE.getKey(subject.getType()))) return;
			var data = subject.getPersistentData();
			if (data.getLongOr("containment:version", 0) > node.version()
					|| data.read("containment:core", StationNode.Link.CODEC).filter(link -> !link.equals(node.link())).isPresent()) return;
			var existing = data.read("containment:specimen", UUIDUtil.CODEC);
			if (existing.isPresent() && !existing.get().equals(pending.specimen())) return;
			data.store("containment:specimen", UUIDUtil.CODEC, pending.specimen());
			if (!node.assign(subject, service, node.version()) && existing.isEmpty()) data.remove("containment:specimen");
		} else if (occupants.isEmpty()) {
			var type = BuiltInRegistries.ENTITY_TYPE.getOptional(species).orElse(null);
			if (type == null || type == EntityType.PLAYER || type == Employees.TYPE.get() || !type.canSummon()) return;
			if (type.create(level, EntitySpawnReason.COMMAND) instanceof LivingEntity subject) {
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
		if (!(subject.level() instanceof ServerLevel level) || !subject.getPersistentData().getBooleanOr("containment:breached", false)) return;
		subject.getPersistentData().remove("containment:breached");
		var rules = FacilitySettings.get(level.getServer());
		FacilityDrops.add(event, level, rules.lootTable(), rules.echoShards());
	}
}
