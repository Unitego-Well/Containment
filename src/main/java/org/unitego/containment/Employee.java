package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.unitego.containment.conductor.ConductorOrders;

import java.util.UUID;

public final class Employee extends PathfinderMob {
	private UUID supervisor;
	private UUID facility;
	private BlockPos gate;
	private int leaving;

	Employee(EntityType<? extends Employee> type, Level level) { super(type, level); }

	void hire(UUID facility, UUID supervisor) {
		this.facility = facility;
		this.supervisor = supervisor;
		setPersistenceRequired();
	}

	public boolean serves(UUID owner, UUID account) {
		return owner.equals(supervisor) && account.equals(facility);
	}

	public boolean onDuty() { return gate != null; }
	boolean supervisedBy(UUID owner) { return owner.equals(supervisor); }

	@Override
	protected void registerGoals() {
		goalSelector.addGoal(1, new MeleeAttackGoal(this, 1, true));
	}

	boolean available(ServerPlayer actor, BlockPos station, UUID account) {
		return isAlive() && !isNoAi() && !onDuty() && !ConductorOrders.assigned(this)
				&& serves(actor.getUUID(), account) && station.closerToCenterThan(position(), 64);
	}

	void travel(BlockPos entrance) {
		gate = entrance;
		leaving = 0;
	}

	@Override
	protected void customServerAiStep(ServerLevel level) {
		super.customServerAiStep(level);
		if (gate == null || tickCount % 5 != 0) return;
		if (!level.isLoaded(gate) || !level.getBlockState(gate).is(FacilityBlocks.DOOR.get())) {
			finish();
			return;
		}
		var door = level.getBlockState(gate);
		var facing = door.getValue(DoorBlock.FACING);
		boolean working = WorkPrograms.current(level.getServer()).queue.busy(getUUID());
		if (!working && ++leaving > 120) {
			finish();
			return;
		}
		var direction = working ? facing : facing.getOpposite();
		var destination = gate.relative(direction);
		if (!level.isLoaded(destination)) return;
		if (destination.closerToCenterThan(position(), 0.9)) {
			if (!working) finish();
			else getNavigation().stop();
			return;
		}
		if (gate.closerToCenterThan(position(), 2.5) && !door.getValue(DoorBlock.OPEN)) {
			FacilityBlocks.DOOR.get().setOpen(null, level, door, gate, true);
			level.scheduleTick(gate, FacilityBlocks.DOOR.get(), 20);
		}
		var target = level.getBlockState(gate).getValue(DoorBlock.OPEN) ? destination : gate.relative(direction.getOpposite());
		if (level.isLoaded(target) && (getNavigation().isDone() || tickCount % 20 == 0)) {
			getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1);
		}
	}

	private void finish() {
		getNavigation().stop();
		gate = null;
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.storeNullable("facility", UUIDUtil.CODEC, facility);
		output.storeNullable("supervisor", UUIDUtil.CODEC, supervisor);
		output.storeNullable("gate", BlockPos.CODEC, gate);
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		facility = input.read("facility", UUIDUtil.CODEC).orElse(null);
		supervisor = input.read("supervisor", UUIDUtil.CODEC).orElse(null);
		gate = input.read("gate", BlockPos.CODEC).orElse(null);
	}
}
