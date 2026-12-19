package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class EmployeeRoute {
	static final Codec<EmployeeRoute> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			UUIDUtil.CODEC.fieldOf("unit").forGetter(EmployeeRoute::unit),
			GlobalPos.CODEC.fieldOf("work").forGetter(route -> route.work),
			Gate.CODEC.listOf(1, 2).fieldOf("gates").forGetter(route -> route.gates)
	).apply(fields, EmployeeRoute::new));

	record Legacy(BlockPos door, BlockPos outer, boolean throughOuter) {
		boolean loaded(ServerLevel level) {
			return level.isLoaded(door) && (outer == null || level.isLoaded(outer));
		}

		EmployeeRoute retreat(ServerLevel level, Employee employee, UUID supervisor, UUID facility) {
			if (!loaded(level) || !(level.getBlockEntity(door) instanceof DoorAccess access)) return null;
			var inner = EmployeePaths.lanes(level, door, null);
			if (inner.isEmpty()) return null;
			var station = access.core();
			var unit = station == null ? new UUID(0, 0) : station.unit();
			if (!access.permits(supervisor, unit, true)) return null;
			var node = station == null ? null : station.resolve(level, supervisor);
			if (station != null && (node == null || !facility.equals(node.facility()))) return null;
			var gate = inner.getFirst();
			var gates = List.of(gate);
			if (outer != null) {
				var first = EmployeePaths.lanes(level, outer, gate.from);
				if (first.isEmpty()) return null;
				gates = List.of(first.getFirst(), gate);
			}
			var route = new EmployeeRoute(unit, GlobalPos.of(level.dimension(), gate.into), gates);
			var room = node == null ? null : FacilityRoom.scan(level, node);
			boolean inside = room != null && room.inside(employee.blockPosition());
			route.restore(employee, inside ? gates.size() : outer != null && throughOuter ? 1 : 0, false);
			return route;
		}
	}

	record Gate(BlockPos door, BlockPos from, BlockPos into, Optional<UUID> identity) {
		private static final Codec<Gate> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				BlockPos.CODEC.fieldOf("door").forGetter(Gate::door),
				BlockPos.CODEC.fieldOf("from").forGetter(Gate::from),
				BlockPos.CODEC.fieldOf("into").forGetter(Gate::into),
				UUIDUtil.CODEC.optionalFieldOf("identity").forGetter(Gate::identity)
		).apply(fields, Gate::new));

		BlockPos passage() {
			return from.offset((into.getX() - from.getX()) / 2, 0, (into.getZ() - from.getZ()) / 2);
		}

		boolean matches(ServerLevel level, DoorAccess access) {
			if (identity.isPresent() && !identity.get().equals(access.link().unit())) return false;
			var state = level.getBlockState(door);
			if (!(state.getBlock() instanceof AirlockBlock block) || !block.complete(level, door, state)) return false;
			var facing = state.getValue(DoorBlock.FACING);
			var column = passage();
			var first = FrameControl.isNode(state) ? FrameControl.frame(door, state) : door;
			if (FrameControl.isNode(state)
					&& level.getBlockState(first).getValue(DoorBlock.FACING).getAxis() != facing.getAxis()) return false;
			if (!first.equals(column) && !(block instanceof SecurityGate && state.getValue(SecurityGate.LARGE)
					&& SecurityGate.cell(door, facing, 3).equals(column))) return false;
			return from.equals(column.relative(facing.getOpposite())) && into.equals(column.relative(facing))
					|| from.equals(column.relative(facing)) && into.equals(column.relative(facing.getOpposite()));
		}

		boolean inPassage(Employee employee) {
			return employee.getBoundingBox().intersects(new AABB(passage()).expandTowards(0, 1, 0));
		}

		boolean passed(Employee employee, BlockPos destination) {
			return destination.equals(employee.blockPosition()) && !inPassage(employee);
		}
	}

	private final UUID unit;
	private final GlobalPos work;
	private final List<Gate> gates;
	private int crossed;
	private boolean passing;
	private boolean exiting;
	private int exitTicks;

	EmployeeRoute(UUID unit, GlobalPos work, List<Gate> gates) {
		this.unit = unit;
		this.work = work;
		this.gates = List.copyOf(gates);
	}

	UUID unit() { return unit; }
	BlockPos work() { return work.pos(); }
	int crossed() { return crossed; }
	boolean exiting() { return exiting; }

	Gate current() {
		int index = exiting ? crossed - 1 : crossed;
		return index < 0 || index >= gates.size() ? null : gates.get(index);
	}

	private Gate partner(BlockPos door) {
		if (gates.size() != 2) return null;
		if (gates.getFirst().door.equals(door)) return gates.getLast();
		return gates.getLast().door.equals(door) ? gates.getFirst() : null;
	}

	boolean partnerClosed(ServerLevel level, BlockPos door) {
		if (level.dimension() != work.dimension()) return true;
		var other = partner(door);
		if (other == null) return true;
		if (!level.isLoaded(other.door)) return false;
		return exiting && removed(level, other) || DoorAccess.closed(level, other.door);
	}

	private static boolean removed(ServerLevel level, Gate gate) {
		var column = gate.passage();
		if (!level.isLoaded(column)) return false;
		var controller = level.getBlockState(gate.door).getBlock();
		var passage = level.getBlockState(column).getBlock();
		return !(controller instanceof DoorBlock || controller instanceof GatePart
				|| passage instanceof DoorBlock || passage instanceof GatePart);
	}

	boolean removedPartner(ServerLevel level, BlockPos door, StationNode.Link link) {
		var other = partner(door);
		return exiting && other != null && other.identity.filter(link.unit()::equals).isPresent()
				&& link.position().equals(GlobalPos.of(level.dimension(), other.door))
				&& level.isLoaded(other.door) && removed(level, other);
	}

	private boolean linked(ServerLevel level, Gate gate, DoorAccess access) {
		var other = partner(gate.door);
		if (other == null) return access.partner() == null;
		return access.partner() != null && access.partner().position().equals(GlobalPos.of(level.dimension(), other.door))
				&& other.identity.map(access.partner().unit()::equals).orElseGet(() -> other.door.equals(access.paired()));
	}

	boolean valid(ServerLevel level, StationNode node, FacilityRoom room, Employee employee) {
		var station = node.link();
		if (exiting || level.dimension() != work.dimension() || !unit.equals(station.unit())
				|| !room.hasDoor(gates.getLast().door) || !room.inside(gates.getLast().into)
				|| !room.inside(work()) || !EmployeePaths.walkable(level, employee, work())) return false;
		for (var gate : gates) {
			if (!level.isLoaded(gate.door) || !(level.getBlockEntity(gate.door) instanceof DoorAccess access)
					|| !access.boundTo(node.owner(), station) || !gate.matches(level, access) || !linked(level, gate, access)
					|| !EmployeePaths.supported(level, gate.passage())
					|| !EmployeePaths.walkable(level, employee, gate.from) || !EmployeePaths.walkable(level, employee, gate.into)) return false;
		}
		return true;
	}

	boolean ready(ServerLevel level, Employee employee) {
		if (exiting || crossed != gates.size() || !employee.onGround() || !work().equals(employee.blockPosition())
				|| !EmployeePaths.vacant(level, employee, work())) return false;
		for (var gate : gates) if (!DoorAccess.closed(level, gate.door)) return false;
		return true;
	}

	void restore(Employee employee, int count, boolean returning) {
		crossed = Math.clamp(count, 0, gates.size());
		exiting = returning;
		if (!returning) beginExit(employee);
	}

	private void beginExit(Employee employee) {
		var gate = current();
		if (gate != null && (gate.inPassage(employee) || gate.passed(employee, gate.into))) crossed++;
		passing = false;
		exiting = true;
	}

	boolean tick(ServerLevel level, Employee employee, UUID supervisor, boolean assigned) {
		if (work.dimension() != level.dimension()) return false;
		if (!exiting && !assigned) {
			beginExit(employee);
			EmployeePaths.stop(employee);
		}
		if (exiting && ++exitTicks > 600) return false;
		var gate = current();
		if (gate == null) {
			if (exiting) return false;
			if (employee.blockPosition().equals(work()) || !EmployeePaths.walkable(level, employee, work())
					|| !EmployeePaths.vacant(level, employee, work())) EmployeePaths.stop(employee);
			else EmployeePaths.approach(level, employee, work());
			return true;
		}
		if (!level.isLoaded(gate.door)) {
			EmployeePaths.stop(employee);
			return true;
		}
		var from = exiting ? gate.into : gate.from;
		var destination = exiting ? gate.from : gate.into;
		var state = level.getBlockState(gate.door);
		if ((passing || exiting) && gate.passed(employee, destination)) {
			EmployeePaths.stop(employee);
			if (state.getBlock() instanceof AirlockBlock block && block.isOpen(state)
					&& level.getBlockEntity(gate.door) instanceof DoorAccess access && gate.matches(level, access)) {
				block.closeWhenClear(level, gate.door, state);
			}
			crossed += exiting ? -1 : 1;
			passing = false;
			exitTicks = 0;
			return !exiting || crossed > 0;
		}
		if (!gate.inPassage(employee) && employee.position().distanceToSqr(Vec3.atBottomCenterOf(from)) > 0.16) {
			passing = false;
			if (EmployeePaths.walkable(level, employee, from)) EmployeePaths.approach(level, employee, from);
			else EmployeePaths.stop(employee);
			return true;
		}
		if (!EmployeePaths.walkable(level, employee, destination) || !EmployeePaths.vacant(level, employee, destination)
				|| !partnerClosed(level, gate.door) || !open(level, supervisor, gate, state)
				|| !EmployeePaths.walkable(level, employee, gate.passage()) || !EmployeePaths.vacant(level, employee, gate.passage())) {
			EmployeePaths.stop(employee);
			return true;
		}
		passing = true;
		EmployeePaths.direct(employee, destination);
		return true;
	}

	private boolean open(ServerLevel level, UUID supervisor, Gate gate, BlockState state) {
		if (!(state.getBlock() instanceof AirlockBlock block)) {
			return exiting && removed(level, gate);
		}
		if (!(level.getBlockEntity(gate.door) instanceof DoorAccess access) || !gate.matches(level, access)
				|| !access.permits(supervisor, unit, exiting)) return false;
		if (!linked(level, gate, access) && !(exiting && access.partner() == null)) return false;
		if (!block.isOpen(state) && !block.openFor(level, gate.door, state, 20, this)) return false;
		var controller = level.getBlockState(gate.door);
		var passage = level.getBlockState(gate.passage());
		return controller.is(block) && block.isOpen(controller) && passage.getValueOrElse(DoorBlock.OPEN, false);
	}
}
