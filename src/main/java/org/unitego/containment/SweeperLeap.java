package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.control.EntityGrabUtil;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class SweeperLeap extends Goal {
	private static final Identifier LEAP = Identifier.parse("lobecorp:sweeper_leap");
	private static final Identifier RESISTANCE = Identifier.parse("lobecorp:sweeper_leap_knockback_resistance");
	private static final Identifier SAFE_FALL = Identifier.parse("lobecorp:sweeper_leap_safe_fall_distance");
	private final Sweeper owner;
	private final Set<UUID> contacts = new HashSet<>();
	private LivingEntity target;
	private long nextPathCheck;
	private int windup;
	private int airborne;
	private int recovery;
	private boolean flying;
	private boolean previousFriction;

	SweeperLeap(Sweeper owner) {
		this.owner = owner;
		setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
	}

	boolean flying() { return flying; }

	private boolean valid(LivingEntity candidate) {
		if (candidate == null || candidate == owner || candidate instanceof Sweeper || candidate instanceof Remains
				|| !candidate.isAlive() || candidate.isSpectator() || owner.level() != candidate.level()
				|| !owner.canAttack(candidate) || owner.isAlliedTo(candidate)) return false;
		if (owner.challenge() != null && candidate != owner.getTarget()) return false;
		return !CombatRelations.get(owner.level().getServer()).allied(owner.getUUID(), candidate.getUUID());
	}

	@Override public boolean canUse() {
		long now = owner.level().getGameTime();
		if (now < nextPathCheck || !owner.onGround() || owner.isNoAi() || ResourceBreaks.preventsCombat(owner)
				|| EntitySkillCooldownClock.remaining(owner, LEAP) > 0) return false;
		var candidate = owner.getTarget();
		if (!valid(candidate) || owner.distanceToSqr(candidate) <= 4) return false;
		nextPathCheck = now + 5;
		if (LeapPath.solve(owner, candidate.position()) == null) return false;
		target = candidate;
		return true;
	}

	@Override public boolean canContinueToUse() {
		return owner.isAlive() && !owner.isNoAi() && !ResourceBreaks.preventsCombat(owner)
				&& (flying || recovery > 0 || windup > 0 && target == owner.getTarget() && valid(target));
	}

	@Override public boolean requiresUpdateEveryTick() { return true; }

	@Override public void start() {
		owner.getNavigation().stop();
		windup = 5;
		airborne = 0;
		recovery = 0;
		contacts.clear();
	}

	@Override public void tick() {
		if (!(owner.level() instanceof ServerLevel level)) return;
		if (!owner.isAlive() || owner.isNoAi() || ResourceBreaks.preventsCombat(owner)) {
			stop();
			return;
		}
		if (recovery > 0) {
			recovery--;
			return;
		}
		if (windup > 0) {
			owner.getLookControl().setLookAt(target);
			if (--windup > 0) return;
			var path = LeapPath.solve(owner, target.position());
			if (path == null) return;
			EntitySkillCooldownClock.set(owner, LEAP, 100);
			previousFriction = owner.shouldDiscardFriction();
			owner.setDiscardFriction(true);
			flying = true;
			var resistance = owner.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
			if (resistance != null) resistance.addOrUpdateTransientModifier(new AttributeModifier(RESISTANCE,
					0.8, AttributeModifier.Operation.ADD_VALUE));
			var fall = owner.getAttribute(Attributes.SAFE_FALL_DISTANCE);
			if (fall != null && fall.getValue() < 12) fall.addOrUpdateTransientModifier(new AttributeModifier(SAFE_FALL,
					12 - fall.getValue(), AttributeModifier.Operation.ADD_VALUE));
			owner.setJumping(false);
			owner.setOnGround(false);
			owner.setDeltaMovement(path.movement());
			return;
		}
		if (!flying) return;
		if (++airborne >= 2 && owner.onGround()) {
			finishFlight();
			recovery = 10;
			for (var victim : level.getEntitiesOfClass(LivingEntity.class, owner.getBoundingBox().inflate(2.5), this::valid)) {
				if (victim.getBoundingBox().distanceToSqr(owner.position()) > 6.25 || !owner.doHurtTarget(level, victim)) continue;
				victim.knockback(1, owner.getX() - victim.getX(), owner.getZ() - victim.getZ());
				victim.addEffect(new MobEffectInstance(Stun.EFFECT, 60), owner);
			}
			return;
		}
		var velocity = owner.getDeltaMovement();
		if (airborne >= 40) owner.setDeltaMovement(velocity.x * 0.5, Math.min(-0.5, velocity.y), velocity.z * 0.5);
		if (velocity.horizontalDistanceSqr() > 1e-6) owner.setYRot((float) Math.toDegrees(Math.atan2(-velocity.x, velocity.z)));
		for (var victim : level.getEntitiesOfClass(LivingEntity.class, owner.getBoundingBox().inflate(0.3), this::valid)) {
			contact(level, victim);
		}
	}

	void contact(ServerLevel level, LivingEntity victim) {
		if (!contacts.add(victim.getUUID())) return;
		float damage = (float) (owner.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.15);
		victim.hurtServer(level, owner.damageSources().mobAttack(owner), damage);
		if (victim.getBbWidth() <= 2.5F && victim.getBbHeight() <= 2.5F) EntityGrabUtil.grab(owner, victim, 3);
	}

	private void finishFlight() {
		if (!flying) return;
		flying = false;
		EntityGrabUtil.releaseAll(owner);
		owner.setDiscardFriction(previousFriction);
		var resistance = owner.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
		if (resistance != null) resistance.removeModifier(RESISTANCE);
		var fall = owner.getAttribute(Attributes.SAFE_FALL_DISTANCE);
		if (fall != null) fall.removeModifier(SAFE_FALL);
	}

	@Override public void stop() {
		finishFlight();
		contacts.clear();
		target = null;
		windup = 0;
		recovery = 0;
	}
}
