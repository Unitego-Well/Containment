package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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

	static boolean hire(ServerPlayer actor, BlockPos console, UUID facility) {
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

	static List<Employee> available(ServerPlayer actor, BlockPos station, UUID facility) {
		return actor.level().getEntitiesOfClass(Employee.class, new AABB(station).inflate(64),
				employee -> employee.available(actor, station, facility)).stream()
				.sorted(Comparator.comparingDouble(employee -> employee.distanceToSqr(station.getCenter()))).limit(16).toList();
	}

	static boolean assign(ServerPlayer actor, BlockPos station, UUID id, FacilityService service,
	                      StationNode core, FacilityService.Assignment job) {
		if (!(actor.level().getEntity(id) instanceof Employee employee) || !employee.available(actor, station, core.facility())) return false;
		var site = new StationWork(core);
		if (!service.start(actor, employee, job, site)) return false;
		employee.travel(site.gate(employee.position()));
		return true;
	}
}
