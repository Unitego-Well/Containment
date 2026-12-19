package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.hitbox.HitboxGeometry.Pose;
import org.unitego.seedoflight.api.hitbox.SectorCylinderSize;
import org.unitego.seedoflight.api.hitbox.ServerHitbox;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class SweeperAttack extends MeleeAttackGoal {
	private static final Identifier ATTACK = Identifier.parse("lobecorp:sweeper_attack");
	private static final Identifier MULTIPLIER = Identifier.parse("lobecorp:attack_multiplier");
	private static final SectorCylinderSize SECTOR = new SectorCylinderSize(2, 3, 120);
	private static final int WINDUP = 6;
	private static final int RECOVERY = 14;
	private static final int CONTINUATION = 10;
	private static final int COOLDOWN = 20;
	private static final int LAST_STAGE = 2;
	private static final int MAX_HITS = 2;
	private static final Map<ServerLevel, Set<SweeperAttack>> PENDING = new IdentityHashMap<>();
	private final Sweeper owner;
	private final Set<UUID> hits = new HashSet<>();
	private LivingEntity target;
	private int age;
	private int stage;
	private long expiresAt;

	SweeperAttack(Sweeper owner) {
		super(owner, 1.2, true);
		this.owner = owner;
	}

	static boolean inRange(Sweeper owner, LivingEntity target) {
		return owner.distanceToSqr(target) <= SECTOR.radius() * SECTOR.radius();
	}

	private boolean available() {
		return owner.isAlive() && !owner.isRemoved() && !owner.isNoAi() && !ResourceBreaks.preventsCombat(owner);
	}

	static boolean eligible(Sweeper owner, LivingEntity candidate) {
		if (candidate == null || candidate.level() != owner.level() || !candidate.isAlive() || candidate.isRemoved()
				|| !candidate.isAttackable() || !candidate.attackable() || candidate.isSpectator()
				|| candidate instanceof Player player && player.isCreative()
				|| candidate instanceof CombatParticipant ally && ally.isNaturalCombatAlly(owner)) return false;
		if (candidate instanceof OwnableEntity pet && pet.getRootOwner() instanceof LivingEntity master
				&& (master == owner || owner.isAlliedTo(master.getTeam()))) return false;
		return true;
	}

	private boolean valid(LivingEntity candidate) {
		return eligible(owner, candidate) && Sweeper.hostile(owner, candidate);
	}

	@Override public boolean canUse() {
		var candidate = owner.getTarget();
		return available() && valid(candidate) && (inRange(owner, candidate) || super.canUse());
	}

	@Override public boolean canContinueToUse() {
		return available() && (target != null || super.canContinueToUse() && valid(owner.getTarget()));
	}

	@Override public boolean isInterruptable() { return target == null || age >= WINDUP; }

	@Override protected void checkAndPerformAttack(LivingEntity candidate) {
		if (!available() || target != null && (age < WINDUP || stage == LAST_STAGE)) return;
		long now = owner.level().getGameTime();
		if (target == null && stage > 0 && now >= expiresAt) return;
		if (EntitySkillCooldownClock.remaining(owner, ATTACK) > 0 || !inRange(owner, candidate)
				|| !valid(candidate) || !owner.hasLineOfSight(candidate) || !aim(candidate)) return;
		if (target != null) finish(now);
		target = candidate;
		owner.setAttackStage(stage + 1);
		owner.engage(candidate);
	}

	private boolean aim(LivingEntity candidate) {
		var feet = candidate.position();
		var offset = feet.subtract(owner.position());
		float yaw = offset.horizontalDistanceSqr() == 0 ? owner.getYRot()
				: (float) (Mth.atan2(offset.z, offset.x) * Mth.RAD_TO_DEG) - 90;
		float speed = owner.getHeadRotSpeed();
		float facing = Mth.approachDegrees(owner.yRotO, yaw, speed);
		float body = Mth.approachDegrees(owner.yBodyRotO, yaw, speed);
		float head = Mth.approachDegrees(owner.yHeadRotO, yaw, speed);
		head = body + Mth.clamp(Mth.wrapDegrees(head - body), -owner.getMaxHeadYRot(), owner.getMaxHeadYRot());
		owner.setYRot(facing);
		owner.setYBodyRot(body);
		owner.setYHeadRot(head);
		owner.getLookControl().setLookAt(feet.x, owner.getEyeY(), feet.z, 0, 0);
		return Math.abs(Mth.wrapDegrees(facing - yaw)) <= 0.001F && Math.abs(Mth.wrapDegrees(body - yaw)) <= 0.001F
				&& Math.abs(Mth.wrapDegrees(head - yaw)) <= 0.001F;
	}

	// 只收集本刻实际更新的清道夫。世界刻末按最终姿态判定，整套冷却从下一刻开始递减。
	void schedule(ServerLevel level) {
		if (target != null || stage > 0) PENDING.computeIfAbsent(level, _ -> new LinkedHashSet<>()).add(this);
	}

	static void unload(LevelEvent.Unload event) {
		if (event.getLevel() instanceof ServerLevel level) PENDING.remove(level);
	}

	static void finishTick(LevelTickEvent.Post event) {
		if (!(event.getLevel() instanceof ServerLevel level)) return;
		var pending = PENDING.remove(level);
		if (pending == null) return;
		for (var attack : pending) attack.advance(level);
	}

	private void advance(ServerLevel level) {
		if (owner.level() != level || !available()) {
			cancel();
			return;
		}
		if (target == null) {
			if (stage > 0 && level.getGameTime() >= expiresAt) cooldown();
			return;
		}
		if (++age < WINDUP) return;
		if (age == WINDUP) {
			if (!valid(target) || !inRange(owner, target)) {
				cancel();
				return;
			}
			owner.swing(InteractionHand.MAIN_HAND);
		}
		if (age == WINDUP + RECOVERY) {
			finish(level.getGameTime());
		} else if (target != null && hits.size() < MAX_HITS) {
			strike(level);
		}
	}

	private void strike(ServerLevel level) {
		var center = owner.position().add(0, SECTOR.height() / 2, 0);
		var pose = new Pose(SECTOR, center, new Vec3(0, -owner.getYRot(), 0));
		// 旧扇形只检查当前姿态，不连接相邻两刻的转身轨迹。成功记录覆盖整段。
		try (var box = new ServerHitbox(level, owner, victim -> target != null && hits.size() < MAX_HITS
				&& !hits.contains(victim.getUUID()) && valid(victim))) {
			box.sweep(pose, (victim, _) -> hit(level, victim));
		}
	}

	private boolean hit(ServerLevel level, LivingEntity victim) {
		var damage = owner.getAttribute(Attributes.ATTACK_DAMAGE);
		var previous = damage == null ? null : damage.getModifier(MULTIPLIER);
		boolean permanent = previous != null && damage.getPermanentModifiers().contains(previous);
		var bonus = new AttributeModifier(MULTIPLIER, stage == LAST_STAGE ? 1.5 : 1,
				AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
		if (previous != null) damage.removeModifier(previous);
		if (damage != null) damage.addTransientModifier(bonus);
		try {
			boolean applied = owner.doHurtTarget(level, victim);
			if (!available()) cancel();
			if (applied && target != null) hits.add(victim.getUUID());
			return applied;
		} finally {
			// 只收回当前一击的临时修饰，保留伤害回调写入的新值。
			if (damage != null && damage.getModifier(MULTIPLIER) == bonus) {
				damage.removeModifier(bonus);
				if (permanent) damage.addPermanentModifier(previous);
				else if (previous != null) damage.addTransientModifier(previous);
			}
		}
	}

	private void finish(long now) {
		cancel();
		if (stage == LAST_STAGE) {
			cooldown();
		} else {
			stage++;
			expiresAt = now + CONTINUATION;
		}
	}

	private void cooldown() {
		stage = 0;
		EntitySkillCooldownClock.set(owner, ATTACK, COOLDOWN);
	}

	void cancel() {
		if (target == null) return;
		target = null;
		age = 0;
		hits.clear();
		owner.setAttackStage(0);
	}

	@Override public void stop() {
		if (age >= WINDUP && available()) cooldown();
		cancel();
		super.stop();
	}
}
