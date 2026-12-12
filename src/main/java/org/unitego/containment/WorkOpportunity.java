package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.network.PacketDistributor;
import org.unitego.seedoflight.api.containment.FacilityService.SiteStatus;

import java.util.Set;
import java.util.UUID;

final class WorkOpportunity {
	private static final Identifier INSTINCT = Identifier.parse("lobecorp:instinct");
	static final Identifier INSIGHT = Identifier.parse("lobecorp:insight");
	private static final Identifier ATTACHMENT = Identifier.parse("lobecorp:attachment");
	static final Identifier REPRESSION = Identifier.parse("lobecorp:repression");
	private static final Set<Identifier> TYPES = Set.of(INSTINCT, INSIGHT, ATTACHMENT, REPRESSION);
	private int attempted = -1;
	private int guarded;
	private int held;
	private WorkCue cue;

	static int window(WorkClock clock, int boxes, Identifier work) {
		int count = boxes >= 3 ? 3 : 2;
		for (int index = 0; index < count; index++) {
			int offset = clock.offset(index, count);
			if (ATTACHMENT.equals(work) ? offset >= 0 && offset < 6 : offset >= -20 && offset < 20) return index;
		}
		return -1;
	}

	void advance(WorkQueue.Session session, StationWork site, LivingEntity actor, double chance, RandomSource random) {
		var type = session.assignment.workType();
		if (!TYPES.contains(type)) return;
		int index = window(session.clock, session.program.boxes(), type);
		if (index < 0) {
			cue = null;
			held = 0;
			return;
		}
		if (index > attempted) {
			attempted = index;
			if (actor instanceof Employee) {
				if (random.nextDouble() < chance) guarded++;
				return;
			}
			if (!(actor instanceof ServerPlayer player)) return;
			var subject = site.specimen(player.level());
			if (subject == null) return;
			BlockPos focus = INSIGHT.equals(type) ? site.scanPoint(index) : subject.blockPosition();
			cue = new WorkCue(session.assignment.unit(), UUID.randomUUID(), type, focus);
			PacketDistributor.sendToPlayer(player, cue);
		}
		if (cue == null || !(actor instanceof ServerPlayer player)) return;
		if (REPRESSION.equals(type)) held = valid(player, site) ? held + 1 : 0;
		if (INSIGHT.equals(type) && player.tickCount % 4 == 0) {
			var pos = cue.focus().getCenter();
			player.level().sendParticles(player, ParticleTypes.END_ROD, false, false, pos.x, pos.y, pos.z, 5, 0.1, 0.1, 0.1, 0);
		}
	}

	boolean respond(ServerPlayer player, WorkCue input, WorkQueue.Session session, StationWork site) {
		if (!input.equals(cue) || REPRESSION.equals(cue.work()) && held < 6 || !valid(player, site)) return false;
		if (site.validate(player, input.unit(), session.assignment.claimVersion()) != SiteStatus.ACTIVE) return false;
		cue = null;
		guarded++;
		return true;
	}

	boolean consume() {
		if (guarded == 0) return false;
		guarded--;
		return true;
	}

	private boolean valid(ServerPlayer player, StationWork site) {
		var subject = site.specimen(player.level());
		if (subject == null || !subject.isAlive()) return false;
		var type = cue.work();
		var hand = player.getMainHandItem();
		double distance = player.distanceToSqr(subject);
		if (INSTINCT.equals(type) && (distance > 6.25 || !hand.isEmpty() && !hand.is(ItemTags.MEAT))) return false;
		if (INSIGHT.equals(type) && (distance < 4 || distance > 64)) return false;
		if (ATTACHMENT.equals(type) && (distance < 4 || distance > 25 || !hand.isEmpty() || !player.getOffhandItem().isEmpty())) return false;
		if (REPRESSION.equals(type) && (distance > 9 || !player.isShiftKeyDown() || !hand.is(Items.STICK))) return false;
		var focus = INSIGHT.equals(type) ? cue.focus().getCenter() : subject.getEyePosition();
		var eye = player.getEyePosition();
		if (!ATTACHMENT.equals(type) && player.getViewVector(1).dot(focus.subtract(eye).normalize()) < 0.93) return false;
		return player.level().clip(new ClipContext(eye, focus, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
				.getType() == HitResult.Type.MISS;
	}
}
