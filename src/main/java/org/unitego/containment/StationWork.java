package org.unitego.containment;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;

import java.util.UUID;

final class StationWork implements FacilityService.Site {
	private final StationNode.Link core;
	private final StationNode.Claim specimen;
	private final UUID facility;
	private FacilityRoom room;
	private int waiting;
	private int checks;
	private boolean entered;

	StationWork(StationNode node) {
		core = node.link();
		specimen = node.claim();
		facility = node.facility();
	}

	@Override
	public SiteStatus validate(LivingEntity worker, UUID unit, long claimVersion) {
		return validate(worker, unit, claimVersion, true);
	}

	SiteStatus validate(LivingEntity worker, UUID unit, long claimVersion, boolean finishing) {
		if (!(worker instanceof ServerPlayer player) || !unit.equals(core.unit())) return SiteStatus.INVALID;
		var level = player.level();
		var node = core.resolve(level, player.getUUID());
		if (node == null || node.version() != claimVersion || !facility.equals(node.facility())
				|| !specimen.equals(node.claim())) return SiteStatus.INVALID;
		if (room != null && !room.loaded(level)) return SiteStatus.INVALID;
		boolean verifyAll = room == null || finishing || ++checks % 10 == 0 || entered && !room.inside(player.blockPosition());
		if (room == null || (verifyAll ? !room.unchanged(level) : room.doorsChanged(level))) {
			room = FacilityRoom.scan(level, node);
		}
		if (room == null || !specimen.present(level, room)) return SiteStatus.INVALID;
		boolean inside = room.inside(player.blockPosition());
		if (!entered) {
			if (waiting++ > 600 || !inside && !room.nearDoor(player.position(), 6)) return SiteStatus.INVALID;
			if (!inside || room.open()) return SiteStatus.PAUSED;
			entered = true;
		}
		if (room.open() && room.nearDoor(player.position(), 3)) return SiteStatus.PAUSED;
		if (!inside) return SiteStatus.LEFT;
		return room.open() ? SiteStatus.PAUSED : SiteStatus.ACTIVE;
	}
}
