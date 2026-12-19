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
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.containment.EmployeeEquipmentEvent;

import java.util.UUID;

public final class Employee extends PathfinderMob {
	private UUID supervisor;
	private UUID facility;
	private BlockPos gate;
	private BlockPos outer;
	private boolean throughOuter;
	private int leaving;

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
		return gate != null || level() instanceof ServerLevel world && WorkPrograms.current(world.getServer()).queue.busy(getUUID());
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

	void travel(BlockPos entrance) {
		gate = entrance;
		outer = level().getBlockEntity(entrance) instanceof DoorAccess access ? access.paired() : null;
		throughOuter = false;
		leaving = 0;
	}

	@Override
	protected void customServerAiStep(ServerLevel level) {
		super.customServerAiStep(level);
		if (gate == null || tickCount % 5 != 0) return;
		boolean working = WorkPrograms.current(level.getServer()).queue.busy(getUUID());
		var next = outer != null && !throughOuter ? outer : gate;
		if (!level.isLoaded(next) || !(level.getBlockState(next).getBlock() instanceof AirlockBlock airlock)
				|| level.getBlockEntity(next) instanceof DoorAccess access && !access.permits(this)) {
			finish();
			return;
		}
		var door = level.getBlockState(next);
		var facing = door.getValue(DoorBlock.FACING);
		var passage = FrameControl.isNode(door) ? FrameControl.frame(next, door) : next;
		if (!working && ++leaving > 120) {
			finish();
			return;
		}
		var direction = working ? facing : facing.getOpposite();
		var destination = passage.relative(direction);
		if (!level.isLoaded(destination)) return;
		if (destination.closerToCenterThan(position(), 0.9)) {
			getNavigation().stop();
			if (outer != null && throughOuter != working) throughOuter = working;
			else if (!working) finish();
			return;
		}
		if (next.closerToCenterThan(position(), 2.5) && !door.getValue(DoorBlock.OPEN)) {
			if (!airlock.openFor(level, next, door, 20)) return;
		}
		var target = level.getBlockState(next).getValue(DoorBlock.OPEN) ? destination : passage.relative(direction.getOpposite());
		if (level.isLoaded(target) && (getNavigation().isDone() || tickCount % 20 == 0)) {
			getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1);
		}
	}

	private void finish() {
		getNavigation().stop();
		gate = null;
		outer = null;
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.storeNullable("facility", UUIDUtil.CODEC, facility);
		output.storeNullable("supervisor", UUIDUtil.CODEC, supervisor);
		output.storeNullable("gate", BlockPos.CODEC, gate);
		output.storeNullable("outer_gate", BlockPos.CODEC, outer);
		output.putBoolean("through_outer", throughOuter);
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		facility = input.read("facility", UUIDUtil.CODEC).orElse(null);
		supervisor = input.read("supervisor", UUIDUtil.CODEC).orElse(null);
		boolean hired = facility != null && supervisor != null;
		if (hired) setPersistenceRequired();
		gate = hired ? input.read("gate", BlockPos.CODEC).orElse(null) : null;
		outer = gate == null ? null : input.read("outer_gate", BlockPos.CODEC).orElse(null);
		throughOuter = outer != null && input.getBooleanOr("through_outer", false);
		leaving = 0;
	}
}
