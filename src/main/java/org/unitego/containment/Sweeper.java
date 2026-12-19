package org.unitego.containment;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.control.Stun;

import java.util.List;
import java.util.UUID;

public final class Sweeper extends PathfinderMob implements Enemy, Stun.Interruptible, CombatParticipant, CommandSkills {
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<Sweeper>> TYPE = TYPES.registerEntityType(
			"sweeper", Sweeper::new, MobCategory.MONSTER, builder -> builder.sized(0.75F, 1.95F));
	private static final EntityDataAccessor<Integer> VARIANT = SynchedEntityData.defineId(Sweeper.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> ATTACK_STAGE = SynchedEntityData.defineId(Sweeper.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(Sweeper.class, EntityDataSerializers.INT);
	static final int ACTION_NONE = 0;
	static final int ACTION_ATTACK_FIRST = 1;
	static final int ACTION_ATTACK_SECOND = 2;
	static final int ACTION_ATTACK_THIRD = 3;
	static final int ACTION_LEAP = 4;
	static final int ACTION_LEAP_FLIGHT = 5;
	static final int ACTION_LEAP_LAND = 6;
	static final int ACTION_CLEAR_START = 7;
	static final int ACTION_CLEAR_LOOP = 8;
	static final int ACTION_CLEAR_END = 9;
	private UUID event;
	private UUID challengeTarget;
	private boolean affiliated;
	private float biomass;
	private long lastCombat;
	private SweeperLeap leap;
	private SweeperAttack attack;
	private int actionUntil;

	static void init(IEventBus bus) {
		TYPES.register(bus);
		SweeperCleanup.init(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 25).add(Attributes.ARMOR, 8).add(Attributes.ARMOR_TOUGHNESS, 2)
				.add(Attributes.ATTACK_DAMAGE, 6).add(Attributes.MOVEMENT_SPEED, 0.23).add(Attributes.ATTACK_KNOCKBACK, 1)
				.add(Attributes.KNOCKBACK_RESISTANCE, 0.4).add(CombatAttributes.SKILL_COOLDOWN_SPEED).build()));
	}

	private Sweeper(EntityType<Sweeper> type, Level level) { super(type, level); }

	@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(VARIANT, 0);
		builder.define(ATTACK_STAGE, 0);
		builder.define(ACTION, ACTION_NONE);
	}

	int variant() { return getEntityData().get(VARIANT); }
	int attackStage() { return getEntityData().get(ATTACK_STAGE); }
	int action() { return getEntityData().get(ACTION); }
	void setAction(int action) {
		actionUntil = 0;
		getEntityData().set(ACTION, action);
	}
	void setActionFor(int action, int ticks) {
		actionUntil = tickCount + Math.max(1, ticks);
		getEntityData().set(ACTION, action);
	}
	void setAttackStage(int stage) {
		getEntityData().set(ATTACK_STAGE, stage);
		setAction(switch (stage) {
			case 1 -> ACTION_ATTACK_FIRST;
			case 2 -> ACTION_ATTACK_SECOND;
			case 3 -> ACTION_ATTACK_THIRD;
			default -> ACTION_NONE;
		});
	}
	UUID challenge() { return event; }
	UUID challengeTarget() { return challengeTarget; }
	@Override public boolean acceptsConductorControl() { return challenge() == null; }
	@Override public List<Offer> commandSkills() { return SweeperCleanup.offers(this); }
	@Override public boolean commandSkill(Identifier id, Mob target) {
		return target == this && SweeperCleanup.command(this, id);
	}

	static boolean hostile(Sweeper owner, LivingEntity candidate) {
		if (candidate instanceof Sweeper || candidate instanceof Remains || !owner.canAttack(candidate)
				|| owner.isAlliedTo(candidate)) return false;
		if (owner.challenge() != null && (candidate != owner.getTarget()
				|| !candidate.getUUID().equals(owner.challengeTarget()))) return false;
		return !CombatRelations.get(owner.level().getServer()).allied(owner.getUUID(), candidate.getUUID());
	}

	@Override protected void registerGoals() {
		leap = new SweeperLeap(this);
		attack = new SweeperAttack(this);
		goalSelector.addGoal(0, leap);
		goalSelector.addGoal(1, attack);
		goalSelector.addGoal(2, new SweeperCleanup(this));
		targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Player.class, true,
				(target, level) -> event == null && !ConductorOrders.assigned(this)));
	}

	static Sweeper spawn(ServerLevel level, UUID event, Challenges.Run run, LivingEntity target, int slot) {
		var mob = TYPE.get().create(level, EntitySpawnReason.COMMAND);
		if (mob == null) return null;
		mob.event = event;
		mob.setPersistenceRequired();
		mob.getEntityData().set(VARIANT, switch (run.mode()) {
			case MEMORY -> 0;
			case MIRROR -> 2 + level.getRandom().nextInt(2);
			default -> level.getRandom().nextInt(4);
		});
		if (!mob.placeForTarget(level, run, target, slot) || !mob.bindTarget(target, run.mode())) return null;
		mob.lookAt(EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
		return level.addFreshEntity(mob) ? mob : null;
	}

	private boolean placeForTarget(ServerLevel level, Challenges.Run run, LivingEntity target, int slot) {
		var direction = run.route().directionAt(target.position());
		var side = new Vec3(-direction.z, 0, direction.x);
		double clearance = (target.getBbWidth() + getBbWidth()) * 0.5;
		for (int distance = 16; distance >= 4; distance -= 4) {
			var behind = target.position().subtract(direction.scale(distance + clearance));
			for (int step = 0; step < 4; step++) {
				int offset = switch ((step + slot) % 4) {
					case 1 -> -2;
					case 2 -> 2;
					case 3 -> -4;
					default -> 0;
				};
				if (placeAt(level, BlockPos.containing(behind.add(side.scale(offset))))) return true;
			}
		}
		// 狭窄设施只有原入口可能落脚，保留首人成功入场后才扣款的原路径。
		var start = run.route().start().pos();
		int radius = Math.min(4, run.rules().width() / 2);
		int diameter = 2 * radius + 1;
		for (int attempt = 0; attempt < diameter * diameter; attempt++) {
			int cell = (radius * diameter + radius + attempt + slot) % (diameter * diameter);
			if (placeAt(level, start.offset(cell % diameter - radius, 0, cell / diameter - radius))) return true;
		}
		return false;
	}

	private boolean placeAt(ServerLevel level, BlockPos pos) {
		if (!Challenges.available(level, pos) || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
			return false;
		}
		setPos(Vec3.atBottomCenterOf(pos));
		return level.noCollision(this) && level.isUnobstructed(this);
	}

	@Override public void interruptForStun() {
		if (attack != null) attack.cancel();
		for (var goal : goalSelector.getAvailableGoals()) {
			if (goal.isRunning() && (goal.getGoal() == leap || goal.getGoal() == attack
					|| goal.getGoal() instanceof SweeperCleanup)) goal.stop();
		}
	}

	public void resetOrder() {
		// TargetGoal 能从自身缓存恢复已清空的攻击目标，先结束原目标再写入新命令。
		for (var goal : targetSelector.getAvailableGoals()) {
			if (goal.isRunning()) goal.stop();
		}
		// 结束旧命令的近战、飞扑或清扫，及时释放已抓取的实体。
		for (var goal : goalSelector.getAvailableGoals()) {
			if (goal.isRunning() && (goal.getGoal() == attack || goal.getGoal() == leap
					|| goal.getGoal() instanceof SweeperCleanup)) goal.stop();
		}
		getMoveControl().setWait();
	}

	@Override public void onRemovedFromLevel() {
		if (level() instanceof ServerLevel level) {
			resetOrder();
			if (affiliated) {
				CombatRelations.get(level.getServer()).remove(getUUID());
				affiliated = false;
			}
			var reason = getRemovalReason();
			if (event != null && reason != null && (reason.shouldDestroy() || reason == RemovalReason.CHANGED_DIMENSION)) {
				Challenges.get(level.getServer()).targets.release(this, false);
			}
		}
		super.onRemovedFromLevel();
	}

	@Override public void travel(Vec3 input) {
		super.travel(leap != null && leap.flying() ? Vec3.ZERO : input);
	}

	@Override public void tick() {
		if (actionUntil > 0 && tickCount >= actionUntil) setAction(ACTION_NONE);
		if (level() instanceof ServerLevel && (isNoAi() || !isAlive() || ResourceBreaks.preventsCombat(this))) interruptForStun();
		if (event != null && isAlive() && level() instanceof ServerLevel level) {
			var server = level.getServer();
			var state = Challenges.get(server);
			var run = state.run(event);
			if (run == null || run.route().start().dimension() != level.dimension()
					|| !run.active(FacilityLedger.get(server), server.overworld().getGameTime())
					|| !state.targets.restore(level, run, this)) {
				discard();
				return;
			}
		}
		super.tick();
		if (attack != null && level() instanceof ServerLevel level) attack.schedule(level);
	}

	boolean bindTarget(LivingEntity target, Mode mode) {
		if (ConductorOrders.assigned(this) || !SweeperAttack.eligible(this, target)
				|| !canAttack(target) || isAlliedTo(target)) return false;
		var relations = CombatRelations.get(level().getServer());
		if (!affiliated && isAddedToLevel()) {
			String faction = switch (mode) {
				case MEMORY -> "archive_memory";
				case TRACE -> "archive_trace";
				case MIRROR -> "archive_mirror";
				case ORDEAL -> "horde_indigo";
			};
			relations.putFaction(faction, relations.enemiesOf(faction));
			relations.assign(getUUID(), faction, event.toString());
			affiliated = true;
		}
		if (relations.allied(getUUID(), target.getUUID())) return false;
		if (getTarget() != target) setTarget(target);
		if (getTarget() != target) return false;
		challengeTarget = target.getUUID();
		return true;
	}

	void engage(Entity other) {
		if (challengeTarget != null && other != null && challengeTarget.equals(other.getUUID())
				&& level() instanceof ServerLevel level) Challenges.get(level.getServer()).targets.engage(this);
	}

	@Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		float before = getHealth();
		boolean accepted = super.hurtServer(level, source, amount);
		if (accepted && getHealth() < before) engage(source.getEntity());
		return accepted;
	}

	float biomass() {
		return Math.min(biomass, getMaxHealth());
	}

	void setBiomass(float amount) {
		biomass = Float.isFinite(amount) ? Math.clamp(amount, 0, getMaxHealth()) : 0;
	}

	@Override public void heal(float amount) {
		float before = getHealth();
		super.heal(amount);
		if (amount > 0 && !isDeadOrDying() && !level().isClientSide()) {
			float excess = amount - Math.max(0, getHealth() - before);
			if (excess > 0) setBiomass(biomass() + excess / 5);
		}
	}

	@Override public boolean doHurtTarget(ServerLevel level, Entity target) {
		if (!(target instanceof LivingEntity living)) return super.doHurtTarget(level, target);
		float before = living.getHealth();
		if (!super.doHurtTarget(level, target)) return false;
		lastCombat = level.getGameTime();
		float lost = before - living.getHealth();
		if (lost > 0) {
			engage(living);
			heal(lost);
		}
		return true;
	}

	static void absorb(LivingDamageEvent.Pre damage) {
		if (!(damage.getEntity() instanceof Sweeper mob) || !(mob.level() instanceof ServerLevel level)) return;
		mob.lastCombat = level.getGameTime();
		float amount = damage.getNewDamage();
		if (!(amount > 0)) return;
		float absorbed = Math.min(amount, mob.biomass());
		mob.setBiomass(mob.biomass() - absorbed);
		damage.setNewDamage(amount - absorbed);
		if (mob.challenge() == null && !ConductorOrders.assigned(mob) && damage.getSource().getEntity() instanceof LivingEntity attacker
				&& mob.canAttack(attacker) && !mob.isAlliedTo(attacker) && !(attacker instanceof Sweeper)) {
			mob.setTarget(attacker);
		}
	}

	void recover(long now) {
		if (now - lastCombat < 40 || biomass() <= 0 || getHealth() >= getMaxHealth()) return;
		float gain = Math.min(biomass(), Math.min(getMaxHealth() - getHealth(), getMaxHealth() * 0.05F / 20));
		setHealth(getHealth() + gain);
		setBiomass(biomass() - gain);
	}

	@Override protected void customServerAiStep(ServerLevel level) {
		recover(level.getGameTime());
		super.customServerAiStep(level);
	}

	@Override public void die(DamageSource source) {
		biomass = 0;
		super.die(source);
		if (event != null && isDeadOrDying() && level() instanceof ServerLevel level) {
			Challenges.get(level.getServer()).targets.release(this, true);
		}
	}

	static void drops(LivingDropsEvent event) {
		if (!(event.getEntity() instanceof Sweeper mob) || mob.event == null || !(mob.level() instanceof ServerLevel level)) return;
		var server = level.getServer();
		var run = Challenges.get(server).run(mob.event);
		if (run == null || !run.active(FacilityLedger.get(server), server.overworld().getGameTime())) return;
		FacilityDrops.add(event, level, run.rules().lootTable(), run.rules().echoShards());
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putInt("Variant", variant());
		output.putFloat("Biomass", biomass());
		output.storeNullable("Challenge", UUIDUtil.CODEC, event);
		output.storeNullable("ChallengeTarget", UUIDUtil.CODEC, challengeTarget);
	}

	@Override protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		getEntityData().set(VARIANT, Math.clamp(input.getIntOr("Variant", 0), 0, 3));
		setBiomass(input.getFloatOr("Biomass", 0));
		event = input.read("Challenge", UUIDUtil.CODEC).orElse(null);
		challengeTarget = event == null ? null : input.read("ChallengeTarget", UUIDUtil.CODEC).orElse(null);
	}
}
