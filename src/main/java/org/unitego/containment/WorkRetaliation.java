package org.unitego.containment;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.combat.CombatResources;
import org.unitego.seedoflight.api.combat.CombatShields;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.WorkContext;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;
import org.unitego.seedoflight.api.containment.WorkRisk;

final class WorkRetaliation {
	static boolean apply(StationWork site, WorkQueue.Session job, LivingEntity worker) {
		var risk = job.program.risk();
		if (risk.retaliation().isEmpty()) return true;
		if (!(worker.level() instanceof ServerLevel level)) return false;
		var subject = site.specimen(level);
		if (subject == null || !subject.isAlive()) return false;
		var assignment = job.assignment;
		var context = new WorkContext(level, worker, job.supervisor, assignment.species(), assignment.workType(),
				job.positive(), job.program.boxes());
		var event = NeoForge.EVENT_BUS.post(new WorkIncidentEvent.Retaliation(context, subject, risk));
		if (!event.isCanceled() && worker.isAlive() && !job.retired()) {
			hurt(level, ToolEffects.recipient(worker, assignment.facility()), subject, risk);
		}
		return worker.isAlive() && !job.retired() && site.validate(worker, assignment.unit(), assignment.claimVersion()) == SiteStatus.ACTIVE;
	}

	private static void hurt(ServerLevel level, LivingEntity worker, LivingEntity subject, WorkRisk risk) {
		float total = CombatResources.resolve(worker, subject, risk.retaliation());
		if (total > 0) CombatShields.hurtResolved(level, worker, worker.damageSources().mobAttack(subject), total);
	}
}
