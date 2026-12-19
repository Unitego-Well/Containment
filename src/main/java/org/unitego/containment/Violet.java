package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Enemy;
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
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CombatResources;
import org.unitego.seedoflight.api.combat.CombatShields;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.containment.WorkRisk.Channel;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
	private int remaining = 3;
	private int recovery;
	private Identifier casting;
	private UUID victim;
	private int windup;
	private float interrupted;
	private int nextStep;

	private Violet(EntityType<Violet> type, Level level) {
		super(type, level);
		if (type == FRUIT.get() && !level.isClientSide()) EntitySkillCooldownClock.set(this, BARRAGE, 100);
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
		return target != null && target.level() == level() && target.isAlive() && !target.isSpectator() && canAttack(target)
				&& !isNaturalCombatAlly(target) && !isAlliedTo(target) && level() instanceof ServerLevel world
				&& !CombatRelations.get(world.getServer()).allied(getUUID(), target.getUUID());
	}

	private int remainingTicks(Identifier skill) {
		return Math.clamp(EntitySkillCooldownClock.remaining(this, skill), recovery, Integer.MAX_VALUE);
	}

	@Override public List<Offer> commandSkills() {
		if (shrine()) return List.of();
		if (remaining == 0) return List.of(new Offer(BURST_SKILL, false, remainingTicks(BURST_SKILL)));
		return List.of(new Offer(ATTACK, true, remainingTicks(ATTACK)), new Offer(BARRAGE, true, remainingTicks(BARRAGE)));
	}

	@Override public boolean commandSkill(Identifier id, Mob target) { return begin(id, target); }

	private boolean begin(Identifier id, LivingEntity target) {
		if (shrine() || !isAlive() || isNoAi() || ResourceBreaks.preventsCombat(this)
				|| remainingTicks(id) > 0 || !(level() instanceof ServerLevel)) return false;
		if (remaining == 0) {
			if (!BURST_SKILL.equals(id)) return false;
			windup = 100;
			recovery = 102;
			interrupted = 0;
			victim = null;
		} else {
			boolean ranged = BARRAGE.equals(id);
			if (!ranged && !ATTACK.equals(id)) return false;
			if (!valid(target) || !hasLineOfSight(target) || distanceTo(target) > (ranged ? 10 : 3.5)) return false;
			windup = ranged ? 40 : 15;
			recovery = ranged ? 41 : 35;
			EntitySkillCooldownClock.set(this, id, ranged ? 100 : 35);
			victim = target.getUUID();
		}
		casting = id;
		getNavigation().stop();
		return true;
	}

	@Override public void interruptForStun() {
		casting = null;
		victim = null;
		windup = 0;
	}

	@Override protected void customServerAiStep(ServerLevel world) {
		super.customServerAiStep(world);
		var target = getTarget();
		if (target != null) getLookControl().setLookAt(target);
		if (shrine()) return;
		if (recovery > 0) recovery--;
		if (ResourceBreaks.preventsCombat(this)) {
			interruptForStun();
			return;
		}
		if (casting != null) {
			if (--windup == 0) finish(world);
			return;
		}
		if (recovery > 0 || ConductorOrders.assigned(this) && target == null) return;
		if (remaining == 0) { begin(BURST_SKILL, this); return; }
		if (!valid(target)) return;
		double distance = distanceTo(target);
		if (distance <= 10 && (distance >= 5 || random.nextFloat() < 0.3F) && begin(BARRAGE, target)) return;
		if (!begin(ATTACK, target) && tickCount % 10 == 0) getNavigation().moveTo(target, 1);
	}

	private void finish(ServerLevel world) {
		var action = casting;
		casting = null;
		if (BURST_SKILL.equals(action)) {
			playSound(BURST.get());
			var center = getBoundingBox().getCenter();
			world.sendParticles(ParticleTypes.EXPLOSION, center.x, center.y, center.z, 8, 1, 1, 1, 0);
			for (var candidate : world.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(8), this::valid)) {
				if (candidate.getBoundingBox().distanceToSqr(center) <= 64) damage(world, candidate, 30);
			}
			discard();
		} else if (world.getEntity(victim) instanceof LivingEntity target && valid(target) && hasLineOfSight(target)) {
			if (BARRAGE.equals(action) && distanceTo(target) <= 10) FruitFlight.scatter(world, this, target);
			if (ATTACK.equals(action) && distanceTo(target) <= 3.5 && damage(world, target, (float) getAttributeValue(Attributes.ATTACK_DAMAGE))
					&& random.nextFloat() < 0.3F) remaining--;
		}
	}

	boolean damage(ServerLevel world, LivingEntity target, float amount) {
		var health = CombatResources.resolve(target, this, Map.of(Channel.EROSION, amount));
		return health > 0 && CombatShields.hurtResolved(world, target, damageSources().mobAttack(this), health);
	}

	@Override public boolean hurtServer(ServerLevel world, DamageSource source, float amount) {
		float before = getHealth();
		boolean accepted = super.hurtServer(world, source, amount);
		if (accepted && BURST_SKILL.equals(casting) && source.getEntity() instanceof LivingEntity) {
			interrupted += Math.max(0, before - getHealth());
			if (interrupted >= getMaxHealth() * 0.2F) {
				remaining = 3;
				casting = null;
				recovery = 0;
			}
		}
		return accepted;
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putInt("AttacksRemaining", remaining);
	}

	@Override protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		remaining = Math.clamp(input.getIntOr("AttacksRemaining", 3), 0, 3);
	}
}
