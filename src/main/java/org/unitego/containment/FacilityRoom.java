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
	private final Set<BlockPos> doorParts = new HashSet<>();
	private final Set<BlockPos> frames = new HashSet<>();
	private final Set<BlockPos> suppressors = new HashSet<>();
	private double strength = 5;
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

	List<BlockPos> entrances(Vec3 position) {
		return doors.stream().sorted(Comparator.comparingDouble((BlockPos door) -> door.distToCenterSqr(position))
				.thenComparing(BlockPos::compareTo)).toList();
	}

	boolean hasDoor(BlockPos position) { return doors.contains(position); }

	boolean nearDoor(Vec3 position, int distance) {
		for (var door : doors) if (door.closerToCenterThan(position, distance)) return true;
		return false;
	}

	boolean loaded(ServerLevel level) {
		for (var pos : chunks.values()) if (!level.isLoaded(pos)) return false;
		return true;
	}

	boolean unchanged(ServerLevel level) {
		if (!ContainmentConfig.dimensions().accepts(bounds)) return false;
		for (var entry : structure.entrySet()) {
			if (level.getBlockState(entry.getKey()) != entry.getValue()) return false;
		}
		return true;
	}

	boolean doorsChanged(ServerLevel level) {
		for (var part : doorParts) if (level.getBlockState(part) != structure.get(part)) return true;
		return false;
	}

	boolean energized(ServerLevel level) {
		if (open()) return false;
		for (var door : doors) {
			var state = structure.get(door);
			if (state.getBlock() instanceof SecurityGate gate && gate.field(level, door, state)) return true;
		}
		return false;
	}

	boolean poweredSuppressor(ServerLevel level) {
		for (var pos : suppressors) if (level.isLoaded(pos) && level.hasNeighborSignal(pos)) return true;
		return false;
	}

	double stability(ServerLevel level, int rating) {
		double minimum = strength;
		for (var door : doors) {
			var state = structure.get(door);
			int grade = state.getBlock() instanceof SecurityGate gate ? (gate.field(level, door, state) ? 5 : 4) : 2;
			minimum = Math.min(minimum, grade);
		}
		return open() ? 0 : Math.clamp(minimum / rating, 0, 1);
	}

	boolean open() {
		for (var door : doorParts) if (structure.get(door).getValue(DoorBlock.OPEN)) return true;
		return false;
	}

	static FacilityRoom scan(ServerLevel level, StationNode core) {
		var room = new FacilityRoom();
		var dimensions = ContainmentConfig.dimensions();
		var seed = core.getBlockPos().relative(core.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
		var frontier = new ArrayDeque<BlockPos>();
		var visited = new HashSet<BlockPos>();
		frontier.add(seed);
		visited.add(seed);
		while (!frontier.isEmpty()) {
			var pos = frontier.removeFirst();
			var state = room.sample(level, pos);
			if (state == null) return null;
			if (state.getBlock() instanceof GatePart) {
				room.doors.add(GatePart.anchor(pos, state));
				room.doorParts.add(pos);
				continue;
			}
			if (state.getBlock() instanceof AirlockBlock) {
				room.doors.add(state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos : pos.below());
				room.doorParts.add(pos);
				continue;
			}
			if (state.getBlock() instanceof DoorBlock) {
				room.frames.add(pos);
				room.doorParts.add(pos);
				continue;
			}
			if (solid(state, pos)) {
				if (state.is(FacilityBlocks.SUPPRESSOR.get())) room.suppressors.add(pos);
				var hardness = state.getDestroySpeed(EmptyBlockGetter.INSTANCE, pos);
				if (hardness >= 0) room.strength = Math.min(room.strength, hardness);
				room.strength = Math.min(room.strength, state.getBlock().getExplosionResistance() / 2);
				continue;
			}
			room.interior.add(pos);
			room.bounds = room.bounds == null ? new AABB(pos) : room.bounds.minmax(new AABB(pos));
			if (!dimensions.fits(room.bounds)) return null;
			for (var direction : DIRECTIONS) {
				var next = pos.relative(direction);
				if (visited.add(next)) frontier.addLast(next);
			}
		}
		if (room.bounds == null || !dimensions.accepts(room.bounds) || room.doors.isEmpty()) return null;
		for (var entry : room.structure.entrySet()) {
			var state = entry.getValue();
			if (state.is(FacilityBlocks.CORE.get()) && !core.getBlockPos().equals(entry.getKey())
					&& room.inside(entry.getKey().relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING)))) return null;
		}
		for (var door : room.doors) if (!room.passage(level, door)) return null;
		return room.frames.isEmpty() ? room : null;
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
		if (base == null || !(base.getBlock() instanceof AirlockBlock door) || !door.complete(level, lower, base)) return false;
		var facing = base.getValue(DoorBlock.FACING);
		if (FrameControl.isNode(base)) {
			var frame = FrameControl.frame(lower, base);
			for (var cell : new BlockPos[]{frame, frame.above()}) {
				if (!frames.remove(cell)) return false;
				var material = structure.get(cell);
				float hardness = material.getDestroySpeed(level, cell);
				strength = Math.min(strength, Math.min(hardness < 0 ? 5 : hardness, material.getBlock().getExplosionResistance() / 2));
				if (!passable(level, cell, facing)) return false;
			}
			return true;
		}
		int parts = door instanceof SecurityGate && base.getValue(SecurityGate.LARGE) ? 6 : 2;
		for (int index = 0; index < parts; index++) {
			var part = SecurityGate.cell(lower, facing, index);
			if (!doorParts.contains(part) || !passable(level, part, facing)) return false;
		}
		return true;
	}
	private boolean passable(ServerLevel level, BlockPos part, Direction facing) {
		var outside = part.relative(facing.getOpposite());
		if (!inside(part.relative(facing)) || inside(outside)) return false;
		var exterior = sample(level, outside);
		return exterior != null && !solid(exterior, outside);
	}

	private static boolean solid(BlockState state, BlockPos pos) {
		return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, pos);
	}
}
