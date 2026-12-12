package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.unitego.containment.StationNode.Link;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class LegacyFixtures {
	private final Link core;
	private final Set<BlockPos> doors;
	private final Set<BlockPos> alarms;
	private final Map<BlockPos, Integer> damage = new HashMap<>();
	private final Map<BlockPos, BlockPos> pairs = new HashMap<>();

	LegacyFixtures(Link core, CompoundTag unit) {
		this.core = core;
		doors = positions(unit, "doors");
		alarms = positions(unit, "alarms");
		for (var entry : unit.read("door_damage", CompoundTag.CODEC.listOf()).orElse(List.of())) {
			var door = door(entry, "door");
			if (door != null) damage.put(door, Math.max(0, entry.getIntOr("value", 0)));
		}
		for (var entry : unit.read("airlocks", CompoundTag.CODEC.listOf()).orElse(List.of())) {
			var door = door(entry, "door");
			var partner = door(entry, "value");
			if (door != null && partner != null && !door.equals(partner)) pairs.put(door, partner);
		}
	}

	private Set<BlockPos> positions(CompoundTag unit, String key) {
		var result = new HashSet<BlockPos>();
		for (var position : unit.read(key, GlobalPos.CODEC.listOf()).orElse(List.of())) {
			if (position.dimension() == core.position().dimension() && position.pos().distSqr(core.position().pos()) <= 32 * 32) result.add(position.pos());
		}
		return result;
	}

	private BlockPos door(CompoundTag entry, String key) {
		return entry.read(key, GlobalPos.CODEC).filter(pos -> pos.dimension() == core.position().dimension())
				.map(GlobalPos::pos).filter(doors::contains).orElse(null);
	}

	Link link(BlockPos position) {
		var key = core.unit() + ":" + position.asLong();
		return new Link(GlobalPos.of(core.position().dimension(), position), UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
	}

	Link partner(BlockPos door) {
		var other = pairs.get(door);
		return other != null && door.equals(pairs.get(other)) ? link(other) : null;
	}

	boolean apply(ServerLevel level, StationNode node, UUID attacker) {
		if (!node.link().equals(core) || node.owner() == null) return false;
		boolean complete = true;
		for (var pos : doors) {
			if (!level.isLoaded(pos)) { complete = false; continue; }
			var state = level.getBlockState(pos);
			if (!(state.getBlock() instanceof AirlockBlock) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
			if (level.getBlockEntity(pos) == null) level.setBlockEntity(new DoorAccess(pos, state));
			if (level.getBlockEntity(pos) instanceof DoorAccess access) {
				access.restore(node, link(pos).unit(), partner(pos), damage.getOrDefault(pos, 0), attacker);
			}
		}
		for (var pos : alarms) {
			if (!level.isLoaded(pos)) { complete = false; continue; }
			var state = level.getBlockState(pos);
			if (!state.is(FacilityBlocks.ALARM.get())) continue;
			if (level.getBlockEntity(pos) == null) level.setBlockEntity(new StationNode(pos, state));
			if (level.getBlockEntity(pos) instanceof StationNode alarm) alarm.restoreAlarm(node);
		}
		return complete;
	}
}
