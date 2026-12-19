package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.FacilityService.Site;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.FacilityService.WorkStatus;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class WorkQueue {
	private static final Map<Identifier, VirtueType> VIRTUES = Map.of(
			WorkOpportunity.INSTINCT, VirtueType.FORTITUDE, WorkOpportunity.INSIGHT, VirtueType.PRUDENCE,
			WorkOpportunity.ATTACHMENT, VirtueType.TEMPERANCE, WorkOpportunity.REPRESSION, VirtueType.JUSTICE);
	private static final List<Integer> LIMITS = List.of(30, 45, 65, 85, 101);

	static final class Session {
		final UUID supervisor;
		final UUID worker;
		final ResourceKey<Level> dimension;
		final Assignment assignment;
		final WorkProgram program;
		final Site site;
		final WorkClock clock = new WorkClock(280);
		private final WorkOpportunity opportunity = new WorkOpportunity();
		private int processed;
		private int positive;
		private boolean paused;
		private boolean retired;
		private int modifierAge;
		private double speedBonus;
		private double successBonus;

		Session(UUID supervisor, UUID worker, ResourceKey<Level> dimension, Assignment assignment, WorkProgram program, Site site) {
			this.supervisor = supervisor;
			this.worker = worker;
			this.dimension = dimension;
			this.assignment = assignment;
			this.program = program;
			this.site = site;
		}

		int positive() { return positive; }
		int negative() { return processed - positive; }
		boolean retired() { return retired; }
		boolean refreshModifiers() { return modifierAge++ % 10 == 0; }
		double speedBonus() { return speedBonus; }
		double successBonus() { return successBonus; }
		void adjust(double speed, double success) {
			speedBonus = speed;
			successBonus = success;
		}
		boolean finishing(double speed) { return clock.finishing(duration(speed)); }

		private void grow(LivingEntity actor) {
			var virtue = VIRTUES.get(assignment.workType());
			if (virtue == null || processed == 0) return;
			int rating = program.risk().rating();
			int limit = LIMITS.get(rating - 1);
			double remaining = limit - Virtues.basePoints(actor, virtue);
			if (remaining <= 0) return;
			double performance = (processed + positive) / (2D * program.boxes());
			Virtues.addBasePoints(actor, virtue, Math.min(remaining, rating * performance * remaining / limit));
		}

		private static int duration(double speed) {
			return Math.clamp(Math.round(280 * (1 - speed / 100)), 200, 360);
		}

		private boolean advance(double speed, double bonus, RandomSource random, LivingEntity actor) {
			clock.advance(duration(speed));
			int due = clock.boxesDue(program.boxes());
			double chance = Math.clamp(program.preferences().get(assignment.workType()) + bonus / 100, 0, 1);
			if (site instanceof StationWork station) opportunity.advance(this, station, actor, chance, random);
			while (processed < due) {
				processed++;
				boolean assisted = opportunity.consume();
				if (random.nextDouble() < chance + (assisted ? 0.15 : 0)) positive++;
				else if (!assisted && site instanceof StationWork station && !WorkRetaliation.apply(station, this, actor)) return false;
			}
			return true;
		}
	}

	private final Map<UUID, Session> units = new HashMap<>();
	private final Set<UUID> workers = new HashSet<>();
	private List<Session> snapshot = List.of();

	List<Session> sessions() {
		if (snapshot.isEmpty() && !units.isEmpty()) snapshot = List.copyOf(units.values());
		return snapshot;
	}

	boolean empty() { return units.isEmpty(); }
	boolean busy(UUID worker) { return workers.contains(worker); }

	boolean assigned(UUID worker, EmployeeRoute route) {
		var session = units.get(route.unit());
		return session != null && session.worker.equals(worker) && session.site instanceof StationWork station
				&& station.route() == route;
	}

	boolean respond(ServerPlayer player, WorkCue cue) {
		var session = units.get(cue.unit());
		return session != null && !session.paused && session.worker.equals(player.getUUID())
				&& player.isAlive() && !player.isSpectator() && session.dimension == player.level().dimension()
				&& session.site instanceof StationWork station && session.opportunity.respond(player, cue, session, station);
	}

	boolean current(Session session) { return units.get(session.assignment.unit()) == session; }

	Optional<WorkStatus> status(UUID supervisor, UUID facility, UUID unit) {
		var session = units.get(unit);
		if (session == null || !session.supervisor.equals(supervisor) || !session.assignment.facility().equals(facility)) {
			return Optional.empty();
		}
		return Optional.of(new WorkStatus(session.assignment, session.worker, session.positive,
				session.negative(), session.program.boxes(), session.paused));
	}

	boolean start(FacilityLedger ledger, Session session) {
		return start(ledger, session, false);
	}

	boolean start(FacilityLedger ledger, Session session, boolean paused) {
		var assignment = session.assignment;
		if (session.retired || !ledger.active(session.supervisor, assignment.facility()) || !session.program.enabled()
				|| !session.program.preferences().containsKey(assignment.workType())
				|| units.containsKey(assignment.unit()) || !workers.add(session.worker)) return false;
		session.paused = paused;
		units.put(assignment.unit(), session);
		snapshot = List.of();
		return true;
	}

	boolean cancel(UUID supervisor, UUID facility, UUID unit) {
		var session = units.get(unit);
		return session != null && session.supervisor.equals(supervisor) && session.assignment.facility().equals(facility)
				&& remove(session);
	}

	void cancelFacility(UUID facility) {
		for (var session : sessions()) {
			if (session.assignment.facility().equals(facility)) remove(session);
		}
	}

	boolean remove(Session session) {
		if (!units.remove(session.assignment.unit(), session)) return false;
		session.retired = true;
		snapshot = List.of();
		workers.remove(session.worker);
		return true;
	}

	boolean tick(FacilityLedger ledger, Session session, SiteStatus status, double speed, double bonus, RandomSource random) {
		return tick(ledger, session, status, speed, bonus, random, null);
	}

	boolean tick(FacilityLedger ledger, Session session, SiteStatus status, double speed, double bonus, RandomSource random, LivingEntity actor) {
		var assignment = session.assignment;
		if (!current(session)) return false;
		if (!ledger.active(session.supervisor, assignment.facility()) || status == SiteStatus.INVALID) {
			remove(session);
			return false;
		}
		session.paused = status == SiteStatus.PAUSED;
		if (session.paused) return false;
		if (status == SiteStatus.ACTIVE) {
			if (!session.advance(speed, bonus, random, actor)) {
				remove(session);
				return false;
			}
			if (session.processed < session.program.boxes()) return false;
		}
		if (!remove(session)) return false;
		boolean settled = ledger.award(session.supervisor, assignment.facility(), assignment.species(), session.program, session.positive);
		if (settled && actor != null) {
			session.grow(actor);
			if (session.site instanceof StationWork station && actor.level() instanceof ServerLevel level) station.settled(level, session);
		}
		return settled && status == SiteStatus.ACTIVE;
	}
}
