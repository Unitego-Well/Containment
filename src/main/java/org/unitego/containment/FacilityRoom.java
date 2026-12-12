package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FacilityRoom {
	private static final Direction[] DIRECTIONS = Direction.values();
	private final Set<BlockPos> interior = new HashSet<>();
	private final Set<BlockPos> doors = new HashSet<>();
	private final Map<BlockPos, BlockState> structure = new HashMap<>();
	private final Map<Long, BlockPos> chunks = new HashMap<>();
	private AABB bounds;
	private List<BlockPos> scanTargets;

	AABB bounds() { return bounds; }
	boolean inside(BlockPos position) { return interior.contains(position); }

	BlockPos scanPoint(int index) {
		if (scanTargets == null) scanTargets = interior.stream().sorted().toList();
		return scanTargets.get(index * scanTargets.size() / 3);
	}

	BlockPos nearestDoor(Vec3 position) {
		return doors.stream().min(Comparator.comparingDouble(door -> door.distToCenterSqr(position))).orElseThrow();
	}

	boolean nearDoor(Vec3 position, int distance) {
		for (var door : doors) if (door.closerToCenterThan(position, distance)) return true;
		return false;
	}

	boolean loaded(ServerLevel level) {
		for (var pos : chunks.values()) if (!level.isLoaded(pos)) return false;
		return true;
	}

	boolean unchanged(ServerLevel level) {
		for (var entry : structure.entrySet()) {
			if (level.getBlockState(entry.getKey()) != entry.getValue()) return false;
		}
		return true;
	}

	boolean doorsChanged(ServerLevel level) {
		for (var door : doors) {
			var upper = door.above();
			if (level.getBlockState(door) != structure.get(door) || level.getBlockState(upper) != structure.get(upper)) return true;
		}
		return false;
	}

	boolean open() {
		for (var door : doors) if (structure.get(door).getValue(DoorBlock.OPEN)) return true;
		return false;
	}

	static FacilityRoom scan(ServerLevel level, StationNode core) {
		var room = new FacilityRoom();
		var seed = core.getBlockPos().relative(core.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
		var frontier = new ArrayDeque<BlockPos>();
		var visited = new HashSet<BlockPos>();
		frontier.add(seed);
		visited.add(seed);
		while (!frontier.isEmpty()) {
			var pos = frontier.removeFirst();
			var state = room.sample(level, pos);
			if (state == null) return null;
			if (state.is(FacilityBlocks.DOOR.get())) {
				room.doors.add(state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos : pos.below());
				continue;
			}
			if (solid(state, pos)) continue;
			room.interior.add(pos);
			room.bounds = room.bounds == null ? new AABB(pos) : room.bounds.minmax(new AABB(pos));
			if (room.bounds.getXsize() > 15 || room.bounds.getZsize() > 15 || room.bounds.getYsize() > 10) return null;
			for (var direction : DIRECTIONS) {
				var next = pos.relative(direction);
				if (visited.add(next)) frontier.addLast(next);
			}
		}
		if (room.bounds == null || room.bounds.getXsize() < 5 || room.bounds.getZsize() < 5
				|| room.bounds.getYsize() < 4 || room.doors.isEmpty()) return null;
		for (var entry : room.structure.entrySet()) {
			var state = entry.getValue();
			if (state.is(FacilityBlocks.CORE.get()) && !core.getBlockPos().equals(entry.getKey())
					&& room.inside(entry.getKey().relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING)))) return null;
		}
		for (var door : room.doors) if (!room.passage(level, door)) return null;
		return room;
	}

	private BlockState sample(ServerLevel level, BlockPos pos) {
		if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) return null;
		chunks.putIfAbsent(BlockPos.asLong(pos.getX() >> 4, 0, pos.getZ() >> 4), pos);
		var state = level.getBlockState(pos);
		structure.put(pos, state);
		return state;
	}

	private boolean passage(ServerLevel level, BlockPos lower) {
		var base = structure.get(lower);
		var top = structure.get(lower.above());
		if (base == null || top == null || !base.is(FacilityBlocks.DOOR.get()) || !top.is(FacilityBlocks.DOOR.get())
				|| base.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER || top.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER
				|| base.getValue(DoorBlock.FACING) != top.getValue(DoorBlock.FACING)
				|| base.getValue(DoorBlock.HINGE) != top.getValue(DoorBlock.HINGE)
				|| base.getValue(DoorBlock.OPEN) != top.getValue(DoorBlock.OPEN)) return false;
		var facing = base.getValue(DoorBlock.FACING);
		for (var part : new BlockPos[]{lower, lower.above()}) {
			var outside = part.relative(facing.getOpposite());
			if (!inside(part.relative(facing)) || inside(outside)) return false;
			var exterior = sample(level, outside);
			if (exterior == null || solid(exterior, outside)) return false;
		}
		return true;
	}

	private static boolean solid(BlockState state, BlockPos pos) {
		return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, pos);
	}
}
