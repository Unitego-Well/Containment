package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CombatResources;
import org.unitego.seedoflight.api.combat.CombatShields;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.DangerRating;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.containment.WorkRisk.Channel;

import java.util.List;
import java.util.Map;

final class Violet extends PathfinderMob implements Enemy, CombatParticipant, CommandSkills, Stun.Interruptible {
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	private static final DeferredRegister.Items EGGS = DeferredRegister.createItems("lobecorp");
	private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, "lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<Violet>> FRUIT = TYPES.registerEntityType("fruit_of_understanding",
			Violet::new, MobCategory.MONSTER, builder -> builder.sized(1.7F, 1.7F).eyeHeight(1).clientTrackingRange(8).updateInterval(3));
	static final DeferredHolder<EntityType<?>, EntityType<Violet>> SHRINE = TYPES.registerEntityType("grant_us_love",
			Violet::new, MobCategory.MONSTER, builder -> builder.fireImmune().immuneTo(Blocks.POWDER_SNOW)
					.sized(2, 5).eyeHeight(2.5F).clientTrackingRange(8).updateInterval(2));
	private static final DeferredHolder<SoundEvent, SoundEvent> WALK = sound("fruit_of_understanding.walk");
	private static final DeferredHolder<SoundEvent, SoundEvent> BURST = sound("fruit_of_understanding.suicide");
	private static final DeferredHolder<SoundEvent, SoundEvent> DEAD = sound("fruit_of_understanding.dead");
	private static final DeferredHolder<SoundEvent, SoundEvent> IDLE = sound("grant_us_love.idle");
	private static final DeferredHolder<SoundEvent, SoundEvent> DEATH = sound("grant_us_love.death");
	private static final Identifier ATTACK = Identifier.parse("lobecorp:fruit_attack");
	private static final Identifier BARRAGE = Identifier.parse("lobecorp:fruit_bullets");
	private static final Identifier BURST_SKILL = Identifier.parse("lobecorp:fruit_self_destruct");
	private static final AttributeModifier MELEE_MOVEMENT = new AttributeModifier(
			Identifier.parse("lobecorp:melee_movement"), -0.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
	private static final int ATTACKS_TO_BURST = 3;
	private static final double MELEE_RANGE = 3.5;
	private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Violet.class, EntityDataSerializers.INT);
	static final int ACTION_NONE = 0;
	static final int ACTION_ATTACK = 1;
	static final int ACTION_BULLET = 2;
	static final int ACTION_SELF_DESTRUCT_CHARGE = 3;
	static final int ACTION_SELF_DESTRUCT_EXPLODE = 4;
	static final int ACTION_SELF_DESTRUCT_INTERRUPTED = 5;
	private int remaining = ATTACKS_TO_BURST;
	private PendingAim pendingAim;
	private int actionTicks;
	private Identifier casting;
	private LivingEntity victim;
	private int windup;
	private float interrupted;
	private int nextStep;
	private int actionUntil;

	private record PendingAim(Identifier skill, LivingEntity target) {}

	private Violet(EntityType<Violet> type, Level level) {
		super(type, level);
		if (type == FRUIT.get() && !level.isClientSide()) EntitySkillCooldownClock.set(this, BARRAGE, 100);
	}

	@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(ACTION, ACTION_NONE);
	}

	int action() { return getEntityData().get(ACTION); }
	private void setAction(int action) {
		actionUntil = 0;
		getEntityData().set(ACTION, action);
	}
	private void setActionFor(int action, int ticks) {
		actionUntil = tickCount + Math.max(1, ticks);
		getEntityData().set(ACTION, action);
	}

	private static DeferredHolder<SoundEvent, SoundEvent> sound(String path) {
		return SOUNDS.register("entity.violet." + path, id -> SoundEvent.createVariableRangeEvent(id));
	}

	static void init(IEventBus bus) {
		for (var type : List.of(FRUIT, SHRINE)) {
			EGGS.registerItem(type.getId().getPath() + "_spawn_egg", SpawnEggItem::new, properties -> properties.spawnEgg(type.get()));
		}
		TYPES.register(bus);
		EGGS.register(bus);
		SOUNDS.register(bus);
		bus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) EGGS.getEntries().forEach(egg -> event.accept(egg.get()));
		});
		bus.addListener((EntityAttributeCreationEvent event) -> {
			event.put(FRUIT.get(), attributes(false));
			event.put(SHRINE.get(), attributes(true));
			DangerRating.Grade.TETH.declare(FRUIT.get());
			DangerRating.Grade.HE.declare(SHRINE.get());
		});
	}

	private static AttributeSupplier attributes(boolean shrine) {
		var builder = Mob.createMobAttributes();
		if (!shrine) builder.add(CombatAttributes.SKILL_COOLDOWN_SPEED);
		return builder.add(Attributes.MAX_HEALTH, shrine ? 350 : 190)
				.add(Attributes.ATTACK_DAMAGE, shrine ? 7 : 3).add(Attributes.MOVEMENT_SPEED, shrine ? 0 : 0.3)
				.add(Attributes.FOLLOW_RANGE, 32).add(Attributes.KNOCKBACK_RESISTANCE, 1)
				.add(Attributes.ATTACK_KNOCKBACK, shrine ? 1 : 0).add(Attributes.GRAVITY, shrine ? 0.1 : 0.08)
				.add(CombatAttributes.PHYSICAL, shrine ? 0.8 : 1).add(CombatAttributes.SPIRIT, shrine ? 2 : 1.5)
				.add(CombatAttributes.EROSION, shrine ? 0.8 : 1).add(CombatAttributes.SOUL, 1).build();
	}

	private boolean shrine() { return getType() == SHRINE.get(); }
	@Override public boolean acceptsConductorControl() { return !shrine(); }
	@Override public boolean isNaturalCombatAlly(Entity entity) { return entity instanceof Violet || entity instanceof Sweeper; }
	@Override public boolean removeWhenFarAway(double distance) { return false; }
	@Override public boolean isPushable() { return !shrine() && super.isPushable(); }
	@Override public boolean isPushedByFluid(FluidType fluid) { return !shrine() && super.isPushedByFluid(fluid); }
	@Override public void setDeltaMovement(Vec3 motion) {
		super.setDeltaMovement(shrine() ? new Vec3(0, Math.min(0, motion.y), 0) : motion);
	}
	@Override public boolean causeFallDamage(double distance, float multiplier, DamageSource source) {
		return !shrine() && super.causeFallDamage(distance, multiplier, source);
	}
	@Override protected SoundEvent getAmbientSound() { return shrine() ? IDLE.get() : null; }
	@Override protected SoundEvent getDeathSound() { return shrine() ? DEATH.get() : DEAD.get(); }
	@Override protected void playStepSound(BlockPos position, BlockState state) {
		if (!shrine() && tickCount >= nextStep) {
			playSound(WALK.get());
			nextStep = tickCount + 60;
		}
	}

	@Override protected void registerGoals() {
		targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, LivingEntity.class, true,
				(target, level) -> !ConductorOrders.assigned(this) && valid(target)));
	}

	boolean valid(LivingEntity target) {
		if (!(level() instanceof ServerLevel world) || target == null || target == this || target.level() != world
				|| !target.isAlive() || target.isSpectator() || !canAttack(target) || isNaturalCombatAlly(target)
				|| isAlliedTo(target)) return false;
		if (!shrine()) {
			if (target.isRemoved() || !target.isAttackable() || !target.attackable()
					|| world.getEntity(target.getUUID()) != target
					|| target instanceof Player player && player.isCreative()
					|| target instanceof CombatParticipant ally && ally.isNaturalCombatAlly(this)) return false;
			if (target instanceof OwnableEntity owned && owned.getRootOwner() instanceof LivingEntity owner
					&& (owner == this || isAlliedTo(owner.getTeam()))) return false;
		}
		return !CombatRelations.get(world.getServer()).allied(getUUID(), target.getUUID());
	}

	private int remainingTicks(Identifier skill) {
		return Math.clamp(EntitySkillCooldownClock.remaining(this, skill), actionTicks, Integer.MAX_VALUE);
	}

	@Override public List<Offer> commandSkills() {
		if (shrine() || !isAlive() || isRemoved() || isNoAi() || pendingAim != null) return List.of();
		if (remaining == 0) return List.of(new Offer(BURST_SKILL, false, remainingTicks(BURST_SKILL)));
		return List.of(new Offer(ATTACK, true, remainingTicks(ATTACK)), new Offer(BARRAGE, true, remainingTicks(BARRAGE)));
	}

	@Override public boolean commandSkill(Identifier id, Mob target) { return begin(id, target, true); }

	private boolean begin(Identifier id, LivingEntity target, boolean commanded) {
		if (casting != null || pendingAim != null || id == null || shrine() || !isAlive() || isRemoved() || isNoAi()
				|| !(level() instanceof ServerLevel) || ResourceBreaks.preventsCombat(this) || remainingTicks(id) > 0) return false;
		if (remaining == 0) {
			if (!BURST_SKILL.equals(id) || target != this) return false;
			windup = 100;
			actionTicks = 102;
			interrupted = 0;
		} else {
			boolean ranged = BARRAGE.equals(id);
			if (!ranged && !ATTACK.equals(id)) return false;
			if (!canReach(target, ranged ? FruitFlight.RANGE : MELEE_RANGE)) return false;
			// 未编队的直接调用没有可重试的指挥命令，沿用同步起手。
			if (!aim(target, commanded && !ConductorOrders.assigned(this))) {
				if (commanded) pendingAim = new PendingAim(id, target);
				return true;
			}
			windup = ranged ? 40 : 15;
			actionTicks = ranged ? 41 : 35;
			EntitySkillCooldownClock.set(this, id, ranged ? 100 : 35);
			victim = target;
		}
		casting = id;
		if (ATTACK.equals(id)) setAction(ACTION_ATTACK);
		else if (BARRAGE.equals(id)) setAction(ACTION_BULLET);
		else setAction(ACTION_SELF_DESTRUCT_CHARGE);
		if (ATTACK.equals(id)) {
			var speed = getAttribute(Attributes.MOVEMENT_SPEED);
			if (speed != null && !speed.hasModifier(MELEE_MOVEMENT.id())) speed.addTransientModifier(MELEE_MOVEMENT);
		} else {
			holdPosition();
		}
		return true;
	}

	boolean canReach(LivingEntity target, double range) {
		return valid(target) && distanceToSqr(target) <= range * range && hasLineOfSight(target);
	}

	private boolean aim(LivingEntity target, boolean immediate) {
		var center = target.getBoundingBox().getCenter();
		var offset = center.subtract(position());
		float yaw = offset.horizontalDistanceSqr() == 0 ? getYRot()
				: (float) (Mth.atan2(offset.z, offset.x) * Mth.RAD_TO_DEG) - 90;
		float speed = immediate ? 180 : getHeadRotSpeed();
		float facing = Mth.approachDegrees(yRotO, yaw, speed);
		float body = Mth.approachDegrees(yBodyRotO, yaw, speed);
		float head = Mth.approachDegrees(yHeadRotO, yaw, speed);
		head = body + Mth.clamp(Mth.wrapDegrees(head - body), -getMaxHeadYRot(), getMaxHeadYRot());
		setYRot(facing);
		setYBodyRot(body);
		setYHeadRot(head);
		getLookControl().setLookAt(center.x, getEyeY(), center.z, 0, 0);
		return Math.abs(Mth.wrapDegrees(facing - yaw)) <= 0.001F && Math.abs(Mth.wrapDegrees(body - yaw)) <= 0.001F
				&& Math.abs(Mth.wrapDegrees(head - yaw)) <= 0.001F;
	}

	private void retryAim(ServerLevel world) {
		var request = pendingAim;
		pendingAim = null;
		if (!ConductorOrders.assigned(this)) return;
		var unit = ConductorData.get(world.getServer()).unit(getUUID());
		if (unit == null || unit.order() != ConductorData.OrderType.NONE) return;
		getNavigation().stop();
		begin(request.skill(), request.target(), true);
	}

	private void holdPosition() {
		getNavigation().stop();
		var motion = getDeltaMovement();
		if (motion != null && motion.horizontalDistanceSqr() > 0) setDeltaMovement(0, motion.y, 0);
	}

	@Override public void travel(Vec3 input) {
		super.travel(casting != null && !ATTACK.equals(casting) ? Vec3.ZERO : input);
	}

	private void clearCast() {
		pendingAim = null;
		if (ATTACK.equals(casting)) {
			var speed = getAttribute(Attributes.MOVEMENT_SPEED);
			if (speed != null) speed.removeModifier(MELEE_MOVEMENT.id());
		}
		casting = null;
		victim = null;
		windup = 0;
		actionTicks = 0;
		interrupted = 0;
		setAction(ACTION_NONE);
	}

	private void cancelCast() {
		boolean interruptedSelfDestruct = BURST_SKILL.equals(casting) && windup > 0;
		if (BURST_SKILL.equals(casting)) remaining = ATTACKS_TO_BURST;
		clearCast();
		if (interruptedSelfDestruct) setActionFor(ACTION_SELF_DESTRUCT_INTERRUPTED, 8);
	}

	@Override public void interruptForStun() { cancelCast(); }

	@Override public void tick() {
		if (actionUntil > 0 && tickCount >= actionUntil) setAction(ACTION_NONE);
		if ((casting != null || pendingAim != null) && (isNoAi() || !isAlive())) cancelCast();
		super.tick();
	}

	@Override public void onRemovedFromLevel() {
		if (casting != null || pendingAim != null) cancelCast();
		super.onRemovedFromLevel();
	}

	@Override protected void customServerAiStep(ServerLevel world) {
		super.customServerAiStep(world);
		var target = getTarget();
		if (shrine()) {
			if (target != null) getLookControl().setLookAt(target);
			return;
		}
		if (ResourceBreaks.preventsCombat(this)) {
			cancelCast();
			return;
		}
		if (pendingAim != null) {
			retryAim(world);
			return;
		}
		if (target != null && !valid(target)) {
			setTarget(null);
			getNavigation().stop();
			target = null;
		}
		if (casting != null) {
			advanceCast(world, target);
			return;
		}
		if (ConductorOrders.assigned(this) && target == null) return;
		if (remaining == 0) { begin(BURST_SKILL, this, false); return; }
		if (target == null) return;
		double distance = distanceTo(target);
		if (distance <= FruitFlight.RANGE && (distance >= 5 || getRandom().nextFloat() < 0.3F)
				&& begin(BARRAGE, target, false)) return;
		if (!begin(ATTACK, target, false)) followTarget(world, target);
	}

	private void followTarget(ServerLevel world, LivingEntity target) {
		getLookControl().setLookAt(target);
		if (world.getGameTime() % 10 == 0) getNavigation().moveTo(target, 0.4);
	}

	private void advanceCast(ServerLevel world, LivingEntity target) {
		if (ATTACK.equals(casting)) {
			if (target != null) followTarget(world, target);
		} else {
			holdPosition();
		}
		if (--actionTicks == 0) {
			boolean exploded = BURST_SKILL.equals(casting);
			clearCast();
			if (exploded) discard();
		} else if (windup > 0 && --windup == 0) {
			activate(world);
		}
	}

	private void activate(ServerLevel world) {
		if (BURST_SKILL.equals(casting)) {
			setActionFor(ACTION_SELF_DESTRUCT_EXPLODE, 35);
			playSound(BURST.get());
			var center = getBoundingBox().getCenter();
			world.sendParticles(ParticleTypes.EXPLOSION, center.x, center.y, center.z, 8, 1, 1, 1, 0);
			for (var candidate : world.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(8), this::valid)) {
				if (!BURST_SKILL.equals(casting)) break;
				if (candidate.getBoundingBox().distanceToSqr(center) <= 64) damage(world, candidate, 30);
			}
		} else if (BARRAGE.equals(casting)) {
			FruitFlight.scatter(world, this, victim);
		} else if (canReach(victim, MELEE_RANGE) && damage(world, victim, (float) getAttributeValue(Attributes.ATTACK_DAMAGE))
				&& remaining > 0 && getRandom().nextFloat() < 0.3F) {
			remaining--;
		}
	}

	boolean damage(ServerLevel world, LivingEntity target, float amount) {
		var health = CombatResources.resolve(target, this, Map.of(Channel.EROSION, amount));
		return health > 0 && CombatShields.hurtResolved(world, target, damageSources().mobAttack(this), health);
	}

	@Override public boolean hurtServer(ServerLevel world, DamageSource source, float amount) {
		float before = getHealth();
		boolean accepted = super.hurtServer(world, source, amount);
		if (accepted) recordDamage(source, before);
		return accepted;
	}

	void recordDamage(DamageSource source, float previousHealth) {
		if (!BURST_SKILL.equals(casting) || windup == 0 || !isAlive()
				|| !(source.getEntity() instanceof LivingEntity)) return;
		interrupted += Math.max(0, previousHealth - getHealth());
		if (interrupted >= getMaxHealth() * 0.2F) cancelCast();
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putInt("AttacksRemaining", remaining);
	}

	@Override protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		clearCast();
		remaining = Math.clamp(input.getIntOr("AttacksRemaining", ATTACKS_TO_BURST), 0, ATTACKS_TO_BURST);
	}
}
