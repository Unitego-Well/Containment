package org.unitego.containment;

import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.combat.ResourceBreaks;

import java.util.Comparator;
import java.util.EnumSet;

final class SweeperCleanup extends Goal {
	private static final DeferredRegister<AttachmentType<?>> TYPES = DeferredRegister.create(
			NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "lobecorp");
	private static final DeferredHolder<AttachmentType<?>, AttachmentType<Float>> PROGRESS = TYPES.register(
			"reassembly_progress", () -> AttachmentType.builder(() -> 0F).build());
	private static final Identifier SWEEP = Identifier.parse("lobecorp:sweeper_sweep");
	private static final Identifier REASSEMBLE = Identifier.parse("lobecorp:sweeper_reassemble");
	private final Sweeper worker;
	private Entity target;
	private int windup;
	private long nextScan;
	private long nextPath;
	private boolean reassembly;

	static void init(IEventBus bus) { TYPES.register(bus); }

	SweeperCleanup(Sweeper worker) {
		this.worker = worker;
		setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
	}

	private boolean available() {
		return worker.isAlive() && !worker.isNoAi() && worker.challenge() == null && worker.getTarget() == null
				&& !ConductorOrders.assigned(worker) && !ResourceBreaks.preventsCombat(worker);
	}

	@Override public boolean canUse() {
		long now = worker.level().getGameTime();
		if (!available() || now < nextScan) return false;
		nextScan = now + 10;
		target = worker.level().getEntities(worker, worker.getBoundingBox().inflate(32, 16, 32), this::eligible)
				.stream().min(Comparator.comparingDouble(worker::distanceToSqr)).orElse(null);
		reassembly = target instanceof Remains remains && remains.represents(Sweeper.TYPE.get());
		return target != null;
	}

	private boolean eligible(Entity entity) {
		if (!entity.isAlive()) return false;
		if (entity instanceof ItemEntity item) return !item.getItem().isEmpty() && EntitySkillCooldownClock.remaining(worker, SWEEP) == 0;
		if (!(entity instanceof Remains remains)) return false;
		if (!remains.represents(Sweeper.TYPE.get())) return EntitySkillCooldownClock.remaining(worker, SWEEP) == 0;
		return EntitySkillCooldownClock.remaining(worker, REASSEMBLE) == 0 && !remains.snapshot().contains("Challenge")
				&& worker.biomass() >= remains.getMaxHealth() * 0.1F;
	}

	@Override public boolean canContinueToUse() {
		return target != null && available() && target.level() == worker.level() && target.isAlive()
				&& (!reassembly || worker.biomass() >= ((Remains) target).getMaxHealth() * 0.1F)
				&& worker.getBoundingBox().inflate(32, 16, 32).intersects(target.getBoundingBox());
	}

	@Override public boolean requiresUpdateEveryTick() { return true; }

	@Override public void start() {
		windup = 17;
		nextPath = 0;
	}

	@Override public void stop() {
		if (worker.getTarget() == null && !ConductorOrders.assigned(worker)) worker.getNavigation().stop();
		EntitySkillCooldownClock.set(worker, SWEEP, 15);
		EntitySkillCooldownClock.set(worker, REASSEMBLE, 15);
		target = null;
		nextScan = worker.level().getGameTime() + 15;
	}

	static boolean near(AABB worker, AABB target) {
		double horizontal = Math.max(0, Math.max(target.minX - worker.maxX, worker.minX - target.maxX));
		double depth = Math.max(0, Math.max(target.minZ - worker.maxZ, worker.minZ - target.maxZ));
		return horizontal * horizontal + depth * depth <= 0.25;
	}

	@Override public void tick() {
		if (!(worker.level() instanceof ServerLevel level) || target == null || !target.isAlive() || !available()) return;
		worker.getLookControl().setLookAt(target);
		boolean inRange = target instanceof Remains remains ? worker.isWithinMeleeAttackRange(remains)
				: worker.distanceToSqr(target) <= 4;
		if (!inRange || !near(worker.getBoundingBox(), target.getBoundingBox())) {
			windup = 17;
			if (level.getGameTime() >= nextPath) {
				nextPath = level.getGameTime() + 10;
				if (!worker.getNavigation().moveTo(target, 1)) target = null;
			}
			return;
		}
		worker.getNavigation().stop();
		if (windup > 0) {
			windup--;
			return;
		}
		if (target instanceof ItemEntity item) {
			var stack = item.getItem();
			if (stack.isEmpty()) return;
			stack.shrink(1);
			if (stack.isEmpty()) item.discard();
			worker.heal(2);
		} else if (target instanceof Remains corpse && !process(level, worker, corpse)) target = null;
	}

	static boolean process(ServerLevel level, Sweeper worker, Remains corpse) {
		if (!corpse.isAlive() || worker.challenge() != null) return false;
		if (!corpse.represents(Sweeper.TYPE.get())) {
			float amount = Math.min(5, corpse.getHealth());
			corpse.setHealth(corpse.getHealth() - amount);
			worker.heal(amount);
			if (!corpse.isAlive()) corpse.discard();
			return corpse.isAlive();
		}
		float cost = corpse.getMaxHealth() * 0.1F;
		if (cost <= 0 || worker.biomass() < cost) return false;
		float progress = corpse.getData(PROGRESS);
		float required = corpse.getMaxHealth() * 0.5F;
		if (progress < required) {
			float amount = Math.min(corpse.getHealth(), Math.min(2, required - progress));
			corpse.setHealth(corpse.getHealth() - amount);
			progress += amount;
			corpse.setData(PROGRESS, progress);
		}
		if (progress < required) return corpse.isAlive();
		var data = corpse.snapshot();
		var original = data.read("UUID", UUIDUtil.CODEC).orElse(null);
		if (original == null || level.getEntity(original) != null || data.contains("Challenge")) return false;
		var revived = Sweeper.TYPE.get().create(level, EntitySpawnReason.LOAD);
		if (revived == null) return false;
		data.remove("Passengers");
		data.remove("active_effects");
		data.remove("DeathTime");
		data.remove("HurtTime");
		revived.load(TagValueInput.create(new ProblemReporter.Collector(), level.registryAccess(), data));
		if (!original.equals(revived.getUUID()) || revived.challenge() != null) return false;
		revived.absSnapTo(corpse.getX(), corpse.getY(), corpse.getZ(), corpse.getYRot(), corpse.getXRot());
		revived.setDeltaMovement(Vec3.ZERO);
		revived.fallDistance = 0;
		revived.clearFire();
		revived.setTicksFrozen(0);
		revived.setAirSupply(revived.getMaxAirSupply());
		revived.setHealth(cost);
		if (!level.addFreshEntity(revived)) return false;
		worker.setBiomass(worker.biomass() - cost);
		corpse.discard();
		return false;
	}
}
