package org.unitego.containment;

import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.ResourceDamageEvent;
import org.unitego.seedoflight.api.combat.ResourceDamageEvent.Resource;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;
import org.unitego.seedoflight.api.containment.WorkContext;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;
import org.unitego.seedoflight.api.containment.WorkRisk;
import org.unitego.seedoflight.api.containment.WorkRisk.Channel;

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
		float physical = scaled(worker, risk, Channel.PHYSICS, CombatAttributes.PHYSICAL);
		float erosion = scaled(worker, risk, Channel.EROSION, CombatAttributes.EROSION);
		float spirit = scaled(worker, risk, Channel.SPIRIT, CombatAttributes.SPIRIT);
		float soul = scaled(worker, risk, Channel.THE_SOUL, CombatAttributes.SOUL);
		float overflow = drain(worker, "containment:rationality", CombatAttributes.MAX_RATIONALITY, spirit + erosion)
				+ drain(worker, "containment:soul", CombatAttributes.MAX_SOUL, soul);
		float total = physical + erosion + overflow;
		if (total > 0) worker.hurtServer(level, worker.damageSources().mobAttack(subject), total);
	}

	private static float scaled(LivingEntity worker, WorkRisk risk, Channel channel, Holder<Attribute> vulnerability) {
		return (float) (risk.retaliation().getOrDefault(channel, 0F) * Math.max(0, worker.getAttributeValue(vulnerability)));
	}

	private static float drain(LivingEntity worker, String key, Holder<Attribute> maximum, float cost) {
		if (cost <= 0) return 0;
		var data = worker.getPersistentData();
		long now = worker.level().getGameTime();
		float limit = (float) worker.getAttributeValue(maximum);
		float recovered = Math.max(0, now - data.getLongOr(key + "_tick", now)) / 20F;
		float current = Math.clamp(data.getFloatOr(key, limit) + recovered, 0, limit);
		var resource = maximum == CombatAttributes.MAX_RATIONALITY ? Resource.SPIRIT : Resource.SOUL;
		var event = NeoForge.EVENT_BUS.post(new ResourceDamageEvent(worker, resource, current, cost));
		float balance = current - event.damage();
		data.putFloat(key, Math.clamp(balance, 0, limit));
		data.putLong(key + "_tick", now);
		return Math.max(0, -balance);
	}
}
