package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.containment.EmployeeEquipmentEvent;

import java.util.UUID;

public final class Employee extends PathfinderMob {
	private UUID supervisor;
	private UUID facility;
	private EmployeeRoute route;
	private EmployeeRoute.Legacy legacy;
	private int loadWait;

	Employee(EntityType<? extends Employee> type, Level level) { super(type, level); }

	void hire(UUID facility, UUID supervisor) {
		this.facility = facility;
		this.supervisor = supervisor;
		setPersistenceRequired();
	}

	public boolean serves(UUID owner, UUID account) {
		return supervisor != null && supervisor.equals(owner) && facility != null && facility.equals(account);
	}

	public boolean onDuty() {
		return route != null || legacy != null
				|| level() instanceof ServerLevel world && WorkPrograms.current(world.getServer()).queue.busy(getUUID());
	}

	boolean canWork(UUID owner, UUID account) {
		return isAlive() && !isNoAi() && serves(owner, account) && !ConductorOrders.assigned(this);
	}

	boolean supervisedBy(UUID owner) {
		return serves(owner, facility) && level() instanceof ServerLevel world && Employees.owns(world, owner, facility);
	}

	@Override
	protected InteractionResult mobInteract(Player player, InteractionHand hand) {
		if (player instanceof ServerPlayer actor && actor.isShiftKeyDown() && isAlive() && level() == actor.level()
				&& Employees.online(actor) && actor.level().getEntity(getUUID()) == this && supervisedBy(actor.getUUID())) {
			var event = NeoForge.EVENT_BUS.post(new EmployeeEquipmentEvent(actor, this, hand));
			if (event.handled()) return InteractionResult.SUCCESS;
		}
		return super.mobInteract(player, hand);
	}

	@Override
	protected void registerGoals() {
		goalSelector.addGoal(1, new MeleeAttackGoal(this, 1, true));
	}

	boolean available(ServerPlayer actor, BlockPos station, UUID account) {
		return level() == actor.level() && canWork(actor.getUUID(), account) && !onDuty()
				&& station.closerToCenterThan(position(), Employees.RANGE);
	}

	EmployeeRoute route() { return route; }

	void travel(EmployeeRoute route) {
		EmployeePaths.stop(this);
		this.route = route;
	}

	@Override
	protected void customServerAiStep(ServerLevel level) {
		super.customServerAiStep(level);
		if (legacy != null) {
			if (!legacy.loaded(level) && ++loadWait <= 600) return;
			route = legacy.retreat(level, this, supervisor, facility);
			legacy = null;
		}
		if (route == null) return;
		boolean assigned = !route.exiting() && WorkPrograms.current(level.getServer()).queue.assigned(getUUID(), route);
		if (!route.tick(level, this, supervisor, assigned)) {
			EmployeePaths.stop(this);
			route = null;
		}
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.storeNullable("facility", UUIDUtil.CODEC, facility);
		output.storeNullable("supervisor", UUIDUtil.CODEC, supervisor);
		if (route != null) {
			output.store("employee_route", EmployeeRoute.CODEC, route);
			output.putInt("employee_crossed", route.crossed());
			output.putBoolean("employee_exiting", route.exiting());
		}
		if (legacy != null) {
			output.store("gate", BlockPos.CODEC, legacy.door());
			output.storeNullable("outer_gate", BlockPos.CODEC, legacy.outer());
			output.putBoolean("through_outer", legacy.throughOuter());
		}
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		facility = input.read("facility", UUIDUtil.CODEC).orElse(null);
		supervisor = input.read("supervisor", UUIDUtil.CODEC).orElse(null);
		boolean hired = facility != null && supervisor != null;
		if (hired) setPersistenceRequired();
		route = hired ? input.read("employee_route", EmployeeRoute.CODEC).orElse(null) : null;
		if (route != null) route.restore(this, input.getIntOr("employee_crossed", 0), input.getBooleanOr("employee_exiting", false));
		legacy = hired && route == null ? input.read("gate", BlockPos.CODEC).map(door -> new EmployeeRoute.Legacy(door,
				input.read("outer_gate", BlockPos.CODEC).orElse(null), input.getBooleanOr("through_outer", false))).orElse(null) : null;
		loadWait = 0;
	}
}
