package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;

import java.util.UUID;

final class StationWork implements FacilityService.Site {
	private final StationNode.Link core;
	private final StationNode.Claim specimen;
	private final UUID facility;
	private final UUID supervisor;
	private FacilityRoom room;
	private EmployeeRoute route;
	private int waiting;
	private int checks;
	private boolean entered;

	StationWork(StationNode node) {
		core = node.link();
		specimen = node.claim();
		facility = node.facility();
		supervisor = node.owner();
	}

	boolean plan(ServerLevel level, StationNode node, Employee employee) {
		room = FacilityRoom.scan(level, node);
		if (room == null || !specimen.present(level, room)) return false;
		route = EmployeePaths.plan(level, node, room, employee);
		return route != null;
	}

	EmployeeRoute route() { return route; }

	BlockPos scanPoint(int index) { return room.scanPoint(index); }

	LivingEntity specimen(ServerLevel level) {
		return specimen.live(level);
	}

	void settled(ServerLevel level, WorkQueue.Session session) {
		if (IncidentBook.DOCTOR.equals(specimen.species()) && session.positive() + session.negative() == session.program.boxes()) {
			var station = core.resolve(level, supervisor);
			var doctor = specimen(level);
			if (station != null && doctor != null && station.version() == session.assignment.claimVersion()) station.bless(level, doctor, session.worker);
		}
		var risk = session.program.risk();
		if (session.negative() <= session.positive() || risk.counter() == 0) return;
		var node = core.resolve(level, supervisor);
		var subject = specimen(level);
		if (node == null || subject == null || node.version() != session.assignment.claimVersion()
				|| !node.decreaseCounter(subject, risk, room)) return;
		breach(level, room.nearestDoor(subject.position()), subject, supervisor);
	}

	static void breach(ServerLevel level, BlockPos door, LivingEntity subject, UUID supervisor) {
		var state = level.getBlockState(door);
		if (state.getBlock() instanceof AirlockBlock airlock && (!(level.getBlockEntity(door) instanceof DoorAccess access)
				|| !access.breach(subject.getUUID()))) airlock.openFor(level, door, state, 100);
		NeoForge.EVENT_BUS.post(new WorkIncidentEvent(subject, true));
		var owner = level.getServer().getPlayerList().getPlayer(supervisor);
		if (owner != null) StationDialogs.notify(owner, "breach");
	}

	@Override
	public SiteStatus validate(LivingEntity worker, UUID unit, long claimVersion) {
		return validate(worker, unit, claimVersion, true);
	}

	SiteStatus validate(LivingEntity worker, UUID unit, long claimVersion, boolean finishing) {
		if (!(worker.level() instanceof ServerLevel level) || !unit.equals(core.unit())) return SiteStatus.INVALID;
		boolean staff = worker instanceof Employee employee && employee.serves(supervisor, facility) && !employee.isNoAi();
		if (!staff && (!(worker instanceof ServerPlayer) || !supervisor.equals(worker.getUUID()))) return SiteStatus.INVALID;
		var node = core.resolve(level, supervisor);
		if (node == null || node.version() != claimVersion || !facility.equals(node.facility())
				|| !specimen.equals(node.claim())) return SiteStatus.INVALID;
		if (room != null && !room.loaded(level)) return SiteStatus.INVALID;
		boolean verifyAll = room == null || finishing || ++checks % 10 == 0 || entered && !room.inside(worker.blockPosition());
		if (room == null || (verifyAll ? !room.unchanged(level) : room.doorsChanged(level))) {
			room = FacilityRoom.scan(level, node);
		}
		if (room == null || !specimen.present(level, room)) return SiteStatus.INVALID;
		boolean inside = room.inside(worker.blockPosition());
		if (worker instanceof Employee employee) {
			if (route == null || employee.route() != route && employee.onDuty()
					|| !route.valid(level, node, room, employee)) return SiteStatus.INVALID;
			if (entered && !inside) return SiteStatus.LEFT;
			if (entered && room.open()) return SiteStatus.PAUSED;
			if (!inside || room.open() || !route.ready(level, employee)) {
				return waiting++ > 600 ? SiteStatus.INVALID : SiteStatus.PAUSED;
			}
			entered = true;
			waiting = 0;
			return SiteStatus.ACTIVE;
		}
		if (!entered) {
			if (waiting++ > 600 || !inside && !room.nearDoor(worker.position(), 6)) return SiteStatus.INVALID;
			if (!inside || room.open()) return SiteStatus.PAUSED;
			entered = true;
		}
		if (room.open() && room.nearDoor(worker.position(), 3)) return SiteStatus.PAUSED;
		if (!inside) return SiteStatus.LEFT;
		return room.open() ? SiteStatus.PAUSED : SiteStatus.ACTIVE;
	}
}
