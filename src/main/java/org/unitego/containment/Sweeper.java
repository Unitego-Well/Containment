package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.UUID;

final class Sweeper extends PathfinderMob implements Enemy {
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<Sweeper>> TYPE = TYPES.registerEntityType(
			"sweeper", Sweeper::new, MobCategory.MONSTER, builder -> builder.sized(0.75F, 1.95F));
	private static final EntityDataAccessor<Integer> VARIANT = SynchedEntityData.defineId(Sweeper.class, EntityDataSerializers.INT);
	private UUID event;
	private boolean passed;
	private float biomass;

	static void init(IEventBus bus) {
		TYPES.register(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 25).add(Attributes.ARMOR, 8).add(Attributes.ARMOR_TOUGHNESS, 2)
				.add(Attributes.ATTACK_DAMAGE, 6).add(Attributes.MOVEMENT_SPEED, 0.23).add(Attributes.ATTACK_KNOCKBACK, 1)
				.add(Attributes.KNOCKBACK_RESISTANCE, 0.4).build()));
	}

	private Sweeper(EntityType<Sweeper> type, Level level) { super(type, level); }

	@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(VARIANT, 0);
	}

	int variant() { return getEntityData().get(VARIANT); }
	UUID challenge() { return event; }

	@Override protected void registerGoals() {
		goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.2, true));
		targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Player.class, true));
	}

	static Sweeper spawn(ServerLevel level, UUID event, Challenges.Run run, int slot) {
		var start = run.route().start().pos();
		var mob = TYPE.get().create(level, EntitySpawnReason.COMMAND);
		if (mob == null) return null;
		mob.event = event;
		mob.setPersistenceRequired();
		mob.getEntityData().set(VARIANT, switch (run.mode()) {
			case MEMORY -> 0;
			case MIRROR -> 2 + level.getRandom().nextInt(2);
			default -> level.getRandom().nextInt(4);
		});
		int radius = Math.min(4, run.rules().width() / 2);
		int diameter = 2 * radius + 1;
		for (int attempt = 0; attempt < diameter * diameter; attempt++) {
			int cell = (radius * diameter + radius + attempt + slot) % (diameter * diameter);
			var pos = start.offset(cell % diameter - radius, 0, cell / diameter - radius);
			if (!Challenges.available(level, pos) || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
			mob.setPos(Vec3.atBottomCenterOf(pos));
			if (level.noCollision(mob) && level.isUnobstructed(mob)) return level.addFreshEntity(mob) ? mob : null;
		}
		return null;
	}

	@Override public void tick() {
		if (event != null && level() instanceof ServerLevel level && (tickCount == 0 || tickCount % 10 == 0)) {
			var server = level.getServer();
			var run = Challenges.get(server).run(event);
			if (run == null || run.route().start().dimension() != level.dimension()
					|| !run.active(FacilityLedger.get(server), server.overworld().getGameTime())) {
				discard();
				return;
			}
			if (getTarget() == null && !isNoAi() && isAlive()) follow(level, run.route());
		}
		super.tick();
	}

	private void follow(ServerLevel level, ChallengeRoute route) {
		if (route.via().closerToCenterThan(position(), 2)) passed = true;
		BlockPos destination = passed ? route.end() : route.via();
		if (passed && destination.closerToCenterThan(position(), 2)) { discard(); return; }
		if (getNavigation().isDone() && Challenges.available(level, destination)) {
			getNavigation().moveTo(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5, 1.1);
		}
		if (biomass > 0 && tickCount % 20 == 0 && getHealth() < getMaxHealth()) {
			float gain = Math.min(biomass, Math.min(getMaxHealth() - getHealth(), getMaxHealth() * 0.05F));
			heal(gain);
			biomass -= gain;
		}
	}

	static void drops(LivingDropsEvent event) {
		if (!(event.getEntity() instanceof Sweeper mob) || mob.event == null || !(mob.level() instanceof ServerLevel level)) return;
		var server = level.getServer();
		var run = Challenges.get(server).run(mob.event);
		if (run == null || !run.active(FacilityLedger.get(server), server.overworld().getGameTime())) return;
		int count = run.rules().echoShards();
		if (count > 0) event.getDrops().add(new ItemEntity(level, mob.getX(), mob.getY(), mob.getZ(), new ItemStack(FacilityBlocks.ECHO.get(), count)));
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putInt("Variant", variant());
		output.putFloat("Biomass", biomass);
		output.storeNullable("Challenge", UUIDUtil.CODEC, event);
		output.putBoolean("PassedWaypoint", passed);
	}

	@Override protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		getEntityData().set(VARIANT, Math.clamp(input.getIntOr("Variant", 0), 0, 3));
		biomass = Math.clamp(input.getFloatOr("Biomass", 0), 0, getMaxHealth());
		event = input.read("Challenge", UUIDUtil.CODEC).orElse(null);
		passed = input.getBooleanOr("PassedWaypoint", false);
	}
}
