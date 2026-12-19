package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.unitego.containment.EmployeeRoute.Gate;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

final class EmployeePaths {
	private EmployeePaths() {}

	static EmployeeRoute plan(ServerLevel level, StationNode core, FacilityRoom room, Employee employee) {
		if (room.inside(employee.blockPosition())) return null;
		var station = core.link();
		if (!level.getEntitiesOfClass(Employee.class, room.bounds().inflate(40), other -> other != employee
				&& other.isAlive() && other.route() != null && other.route().unit().equals(station.unit())).isEmpty()) return null;
		for (var door : room.entrances(employee.position())) {
			if (!(level.getBlockEntity(door) instanceof DoorAccess inner) || !inner.boundTo(core.owner(), station)) continue;
			var outer = inner.paired();
			if (inner.partner() != null && (outer == null || room.hasDoor(outer)
					|| !(level.getBlockEntity(outer) instanceof DoorAccess access) || !access.boundTo(core.owner(), station))) continue;
			for (var lane : lanes(level, door, null)) {
				if (!room.inside(lane.into()) || !clear(level, employee, lane)) continue;
				var gates = List.of(lane);
				if (outer != null) {
					var first = lanes(level, outer, lane.from()).stream().filter(gate -> !room.inside(gate.into())
							&& !room.inside(gate.from()) && clear(level, employee, gate) && reachable(level, employee, gate.from())
							&& connected(level, employee, room, gate.into(), lane.from()) != null).findFirst().orElse(null);
					if (first == null) continue;
					gates = List.of(first, lane);
				} else if (!reachable(level, employee, lane.from())) continue;
				var work = connected(level, employee, room, lane.into(), core.getBlockPos());
				if (work != null) return new EmployeeRoute(station.unit(), GlobalPos.of(level.dimension(), work), gates);
			}
		}
		return null;
	}

	static List<Gate> lanes(ServerLevel level, BlockPos door, BlockPos toward) {
		if (!level.isLoaded(door) || !(level.getBlockEntity(door) instanceof DoorAccess access)) return List.of();
		var state = level.getBlockState(door);
		if (!(state.getBlock() instanceof AirlockBlock block) || !block.complete(level, door, state)) return List.of();
		var facing = state.getValue(DoorBlock.FACING);
		var passage = FrameControl.isNode(state) ? FrameControl.frame(door, state) : door;
		if (FrameControl.isNode(state)
				&& level.getBlockState(passage).getValue(DoorBlock.FACING).getAxis() != facing.getAxis()) return List.of();
		var inward = facing;
		if (toward != null) {
			double forward = passage.relative(facing).distSqr(toward);
			double back = passage.relative(facing.getOpposite()).distSqr(toward);
			if (forward == back) return List.of();
			if (forward > back) inward = facing.getOpposite();
		}
		var first = lane(access, passage, inward);
		if (block instanceof SecurityGate && state.getValue(SecurityGate.LARGE)) {
			return List.of(first, lane(access, SecurityGate.cell(door, facing, 3), inward));
		}
		return List.of(first);
	}

	private static Gate lane(DoorAccess access, BlockPos passage, Direction inward) {
		return new Gate(access.getBlockPos(), passage.relative(inward.getOpposite()), passage.relative(inward),
				Optional.of(access.link().unit()));
	}

	private static boolean clear(ServerLevel level, Employee employee, Gate gate) {
		return supported(level, gate.passage()) && walkable(level, employee, gate.from()) && walkable(level, employee, gate.into())
				&& vacant(level, employee, gate.into());
	}

	// Between doors the exact landing must be reachable. Inside, pick the reachable floor nearest the core.
	private static BlockPos connected(ServerLevel level, Employee employee, FacilityRoom room, BlockPos entry, BlockPos target) {
		boolean inside = room.inside(entry);
		var pending = new ArrayDeque<BlockPos>();
		var visited = new HashSet<BlockPos>();
		pending.add(entry);
		visited.add(entry);
		BlockPos best = null;
		while (!pending.isEmpty()) {
			var current = pending.removeFirst();
			if (!inside && current.equals(target)) return target;
			if (inside && !current.equals(entry) && (best == null || current.distSqr(target) < best.distSqr(target)
					|| current.distSqr(target) == best.distSqr(target) && current.compareTo(best) < 0)
					&& vacant(level, employee, current)) best = current;
			for (var direction : Direction.Plane.HORIZONTAL) {
				var next = current.relative(direction);
				if (!level.isLoaded(next)) continue;
				if (!inside && entry.distManhattan(next) + next.distManhattan(target) > Employees.RANGE) continue;
				if (!supported(level, next)) next = next.below();
				else if (level.getBlockState(next).isFaceSturdy(level, next, Direction.UP)) next = next.above();
				if (room.inside(next) != inside || inside && room.inside(next.below()) || visited.contains(next)) continue;
				if (!walkable(level, employee, next)) continue;
				var block = level.getBlockState(next).getBlock();
				if (block instanceof DoorBlock || block instanceof GatePart) continue;
				if (current.getY() != next.getY()) {
					var lower = current.getY() < next.getY() ? current : next;
					if (!level.noCollision(employee, bounds(employee, lower.above()))) continue;
				}
				visited.add(next);
				pending.addLast(next);
			}
		}
		return best;
	}

	private static AABB bounds(Employee employee, BlockPos feet) {
		return employee.getBoundingBox().move(Vec3.atBottomCenterOf(feet).subtract(employee.position()));
	}

	static boolean supported(ServerLevel level, BlockPos feet) {
		var floor = feet.below();
		return level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP);
	}

	static boolean walkable(ServerLevel level, Employee employee, BlockPos feet) {
		if (!level.isLoaded(feet) || level.isOutsideBuildHeight(feet.above())) return false;
		var box = bounds(employee, feet);
		return level.getWorldBorder().isWithinBounds(box) && supported(level, feet) && level.noCollision(employee, box);
	}

	static boolean vacant(ServerLevel level, Employee employee, BlockPos feet) {
		return level.getEntitiesOfClass(LivingEntity.class, bounds(employee, feet),
				other -> other != employee && other.isAlive() && !other.isSpectator()).isEmpty();
	}

	private static boolean reachable(ServerLevel level, Employee employee, BlockPos target) {
		return target.equals(employee.blockPosition()) || path(level, employee, target) != null;
	}

	private static Path path(ServerLevel level, Employee employee, BlockPos target) {
		var path = employee.getNavigation().createPath(target, 0, Employees.RANGE);
		if (path == null || !path.canReach() || path.getNodeCount() == 0) return null;
		// Navigation may otherwise take a shortcut through another open entrance.
		for (int index = path.getNextNodeIndex(); index < path.getNodeCount(); index++) {
			var pos = BlockPos.containing(path.getEntityPosAtNode(employee, index));
			if (!level.isLoaded(pos)) return null;
			var block = level.getBlockState(pos).getBlock();
			if (block instanceof DoorBlock || block instanceof GatePart) return null;
		}
		return path;
	}

	static void approach(ServerLevel level, Employee employee, BlockPos target) {
		var navigation = employee.getNavigation();
		if (target.equals(employee.blockPosition())) {
			direct(employee, target);
		} else if (employee.tickCount % 5 == 0 && (navigation.isDone() || employee.tickCount % 20 == 0)) {
			var path = path(level, employee, target);
			if (path == null || !navigation.moveTo(path, 1)) stop(employee);
		}
	}

	static void direct(Employee employee, BlockPos target) {
		employee.getNavigation().stop();
		employee.getMoveControl().setWantedPosition(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1);
	}

	static void stop(Employee employee) {
		employee.getNavigation().stop();
		employee.getMoveControl().setWait();
	}
}
