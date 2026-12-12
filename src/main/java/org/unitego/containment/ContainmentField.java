package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;

final class ContainmentField {
	static void teleport(EntityTeleportEvent event) {
		var destination = BlockPos.containing(event.getTargetX(), event.getTargetY(), event.getTargetZ());
		if (blocks(event.getEntity(), event.getTargetLevel().dimension(), destination)) event.setCanceled(true);
	}

	static void travel(EntityTravelToDimensionEvent event) {
		var entity = event.getEntity();
		if (entity.level().dimension() != event.getDimension() && blocks(entity, event.getDimension(), entity.blockPosition())) {
			event.setCanceled(true);
		}
	}

	static boolean blocks(Entity entity, ResourceKey<Level> dimension, BlockPos destination) {
		if (!(entity.level() instanceof ServerLevel level)) return false;
		var link = entity.getPersistentData().read("containment:core", StationNode.Link.CODEC).orElse(null);
		if (link == null || link.position().dimension() != level.dimension()) return false;
		var position = link.position().pos();
		if (!level.isLoaded(position) || !(level.getBlockEntity(position) instanceof StationNode node)
				|| !node.link().equals(link) || node.isRemoved() || node.claim() == null
				|| !node.claim().entity().equals(entity.getUUID())) return false;
		var room = FacilityRoom.scan(level, node);
		return room != null && room.energized(level) && node.claim().present(level, room)
				&& (dimension != level.dimension() || !room.inside(destination));
	}
}
