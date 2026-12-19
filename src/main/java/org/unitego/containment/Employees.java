package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.containment.FacilityService;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Employees {
	static final int RANGE = 64;
	private static final int ROSTER_SIZE = 16;
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<Employee>> TYPE = register();

	private static DeferredHolder<EntityType<?>, EntityType<Employee>> register() {
		return TYPES.registerEntityType("facility_employee", Employee::new, MobCategory.CREATURE,
				builder -> builder.sized(0.6F, 1.8F));
	}

	static void init(IEventBus bus) {
		TYPES.register(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Mob.createMobAttributes()
				.add(Attributes.MOVEMENT_SPEED, 0.3).add(Attributes.FOLLOW_RANGE, 64).add(Attributes.ATTACK_DAMAGE, 2)
				.add(CombatAttributes.WORK_SPEED).add(CombatAttributes.WORK_SUCCESS).build()));
	}

	static Map<Integer, Integer> fee(Inventory inventory, int remaining) {
		var payment = new LinkedHashMap<Integer, Integer>();
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE && remaining > 0; slot++) {
			var stack = inventory.getItem(slot);
			if (!stack.is(Items.EMERALD)) continue;
			int cost = Math.min(remaining, stack.getCount());
			payment.put(slot, cost);
			remaining -= cost;
		}
		return remaining == 0 ? payment : Map.of();
	}

	static boolean online(ServerPlayer actor) {
		return actor.isAlive() && !actor.isSpectator()
				&& actor.level().getServer().getPlayerList().getPlayer(actor.getUUID()) == actor;
	}

	static boolean owns(ServerLevel level, UUID supervisor, UUID facility) {
		return facility != null && FacilityLedger.get(level.getServer()).intake(supervisor, facility) != null;
	}

	private static StationNode linkedCore(ServerPlayer actor, BlockPos position, StationBlock.Kind kind, UUID facility) {
		var level = actor.level();
		if (!online(actor) || !level.isLoaded(position) || !(level.getBlockEntity(position) instanceof StationNode station)
				|| station.kind() != kind) return null;
		var core = station.core(actor);
		return core != null && owns(level, actor.getUUID(), facility) && facility.equals(core.facility()) ? core : null;
	}

	static boolean hire(ServerPlayer actor, BlockPos console, UUID facility) {
		if (linkedCore(actor, console, StationBlock.Kind.CONSOLE, facility) == null) return false;
		var inventory = actor.getInventory();
		var cost = fee(inventory, FacilitySettings.get(actor.level().getServer()).hireEmeralds());
		if (cost.isEmpty()) return false;
		var level = actor.level();
		var employee = TYPE.get().create(level, EntitySpawnReason.COMMAND);
		if (employee == null) return false;
		employee.hire(facility, actor.getUUID());
		for (var direction : Direction.Plane.HORIZONTAL) {
			var pos = console.relative(direction);
			if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)
					|| !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
			employee.absSnapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
			if (!level.noCollision(employee)) continue;
			if (!level.addFreshEntity(employee)) break;
			cost.forEach(inventory::removeItem);
			inventory.setChanged();
			return true;
		}
		employee.discard();
		return false;
	}

	private static List<Employee> candidates(ServerPlayer actor, BlockPos station, UUID facility) {
		return actor.level().getEntitiesOfClass(Employee.class, new AABB(station).inflate(RANGE),
				employee -> employee.available(actor, station, facility));
	}

	private static Comparator<Employee> priority(BlockPos station) {
		var center = station.getCenter();
		return Comparator.comparingDouble((Employee employee) -> employee.distanceToSqr(center)).thenComparing(Employee::getUUID);
	}

	static List<Employee> available(ServerPlayer actor, BlockPos station, UUID facility) {
		if (!online(actor) || !owns(actor.level(), actor.getUUID(), facility)) return List.of();
		return candidates(actor, station, facility).stream().sorted(priority(station)).limit(ROSTER_SIZE).toList();
	}

	static boolean assign(ServerPlayer actor, BlockPos station, UUID id, FacilityService service,
	                      StationNode core, FacilityService.Assignment job) {
		if (core == null || linkedCore(actor, station, StationBlock.Kind.TERMINAL, job.facility()) != core
				|| !job.unit().equals(core.link().unit()) || job.claimVersion() != core.version() || core.claim() == null
				|| !job.species().equals(core.claim().species())) return false;
		if (!(actor.level().getEntity(id) instanceof Employee employee) || !id.equals(employee.getUUID())
				|| !employee.available(actor, station, job.facility())) return false;
		var order = priority(station);
		long ahead = candidates(actor, station, job.facility()).stream()
				.filter(other -> order.compare(other, employee) < 0).limit(ROSTER_SIZE).count();
		if (ahead == ROSTER_SIZE) return false;
		var site = new StationWork(core);
		if (!site.plan(actor.level(), core, employee) || !service.start(actor, employee, job, site)) return false;
		employee.travel(site.route());
		return true;
	}
}
