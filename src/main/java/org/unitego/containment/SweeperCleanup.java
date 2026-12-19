package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.combat.ResourceBreaks;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class SweeperCleanup extends Goal {
	private static final DeferredRegister<AttachmentType<?>> TYPES = DeferredRegister.create(
			NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "lobecorp");
	private static final DeferredHolder<AttachmentType<?>, AttachmentType<SweeperReassembly>> PROGRESS = TYPES.register(
			"reassembly_progress", () -> AttachmentType.builder(SweeperReassembly::new).build());
	private static final Identifier SWEEP = Identifier.parse("lobecorp:sweeper_sweep");
	private static final Identifier REASSEMBLE = Identifier.parse("lobecorp:sweeper_reassemble");
	private static final int WINDUP = 17;
	private static final int RECOVERY = 15;
	private final Sweeper worker;
	private final Set<UUID> skipped = new HashSet<>();
	private OrderType order;
	private String team;
	private Entity target;
	private SweeperReassembly aid;
	private int windup = WINDUP;
	private boolean working;
	private long nextScan;
	private long nextPath;
	private long progressAt;
	private Vec3 lastPosition;
	private Vec3 targetPosition;
	private Vec3 destination;
	private int nextSide;
	private int replans;

	static void init(IEventBus bus) { TYPES.register(bus); }

	SweeperCleanup(Sweeper worker) {
		this.worker = worker;
		setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
	}

	static OrderType order(Identifier skill) {
		if (SWEEP.equals(skill)) return OrderType.CLEANUP;
		if (REASSEMBLE.equals(skill)) return OrderType.REASSEMBLE;
		return null;
	}

	private static Offer offer(Sweeper worker, Identifier skill) {
		return new Offer(skill, false, Math.clamp(EntitySkillCooldownClock.remaining(worker, skill), 0, Integer.MAX_VALUE));
	}

	static List<Offer> offers(Sweeper worker) {
		if (!(worker.level() instanceof ServerLevel level) || !ConductorOrders.assigned(worker)
				|| ResourceBreaks.preventsCombat(worker) || ConductorData.get(level.getServer()).current(worker) == null) return List.of();
		return List.of(offer(worker, SWEEP), offer(worker, REASSEMBLE));
	}

	static boolean command(Sweeper worker, Identifier skill) {
		var next = order(skill);
		if (next == null || !(worker.level() instanceof ServerLevel level) || ResourceBreaks.preventsCombat(worker)
				|| EntitySkillCooldownClock.remaining(worker, skill) > 0) return false;
		var data = ConductorData.get(level.getServer());
		var current = data.current(worker);
		if (current == null) return false;
		return current.order() == next || data.update(worker, state -> state.command(next, null, worker.position()));
	}

	private boolean available() {
		return worker.isAlive() && !worker.isRemoved() && !worker.isNoAi() && worker.challenge() == null
				&& worker.getTarget() == null && !ResourceBreaks.preventsCombat(worker);
	}

	@Override public boolean canUse() {
		if (!(worker.level() instanceof ServerLevel level) || !available()) return false;
		if (ConductorOrders.assigned(worker)) {
			var unit = ConductorData.get(level.getServer()).current(worker);
			if (unit == null || unit.order() != OrderType.CLEANUP && unit.order() != OrderType.REASSEMBLE) return false;
			order = unit.order();
			team = unit.team();
			return true;
		}
		long now = level.getGameTime();
		if (now < nextScan) return false;
		nextScan = now + 10;
		return select(level);
	}

	private boolean select(ServerLevel level) {
		target = level.getEntities(worker, worker.getBoundingBox().inflate(32, 16, 32), this::eligible)
				.stream().min(Comparator.comparingDouble(worker::distanceToSqr)).orElse(null);
		if (target == null) return false;
		if (target instanceof Remains remains && remains.represents(Sweeper.TYPE.get())) {
			aid = remains.getData(PROGRESS);
			aid.join(worker, team);
		}
		windup = WINDUP;
		nextPath = 0;
		lastPosition = worker.position();
		targetPosition = target.position();
		destination = null;
		nextSide = 0;
		progressAt = level.getGameTime();
		replans = 0;
		worker.setAction(Sweeper.ACTION_CLEAR_START);
		return true;
	}

	private boolean eligible(Entity entity) {
		if (!entity.isAlive() || entity.isRemoved() || entity.level() != worker.level() || skipped.contains(entity.getUUID())) return false;
		if (entity instanceof Remains remains && remains.represents(Sweeper.TYPE.get())) {
			return order != OrderType.CLEANUP && (order != null || EntitySkillCooldownClock.remaining(worker, REASSEMBLE) == 0)
					&& remains.getData(PROGRESS).available(worker, team, remains);
		}
		return order != OrderType.REASSEMBLE && (order != null || EntitySkillCooldownClock.remaining(worker, SWEEP) == 0)
				&& (entity instanceof Remains || entity instanceof ItemEntity item && !item.getItem().isEmpty());
	}

	private boolean validTarget() {
		return target != null && eligible(target) && worker.level().getEntity(target.getUUID()) == target
				&& worker.getBoundingBox().inflate(32, 16, 32).intersects(target.getBoundingBox());
	}

	@Override public boolean canContinueToUse() {
		if (!available()) return false;
		if (order == null) return !ConductorOrders.assigned(worker) && validTarget();
		var current = ConductorData.get(worker.level().getServer()).current(worker);
		return current != null && current.order() == order && team.equals(current.team());
	}

	@Override public boolean requiresUpdateEveryTick() { return true; }

	@Override public void start() {
		working = order == null;
	}

	private void releaseTarget() {
		boolean hadWork = working || target != null;
		if (aid != null) aid.leave(worker);
		aid = null;
		if (target != null) {
			worker.getNavigation().stop();
			worker.getMoveControl().setWait();
		}
		target = null;
		destination = null;
		targetPosition = null;
		lastPosition = null;
		if (working) {
			for (var skill : List.of(SWEEP, REASSEMBLE)) {
				if (EntitySkillCooldownClock.remaining(worker, skill) < RECOVERY) EntitySkillCooldownClock.set(worker, skill, RECOVERY);
			}
			working = false;
		}
		if (hadWork) worker.setActionFor(Sweeper.ACTION_CLEAR_END, 10);
		windup = WINDUP;
	}

	@Override public void stop() {
		if (target == null && worker.getTarget() == null && !ConductorOrders.assigned(worker)) worker.getNavigation().stop();
		releaseTarget();
		skipped.clear();
		order = null;
		team = null;
		nextScan = worker.level().getGameTime() + RECOVERY;
	}

	static boolean near(AABB worker, AABB target) {
		double horizontal = Math.max(0, Math.max(target.minX - worker.maxX, worker.minX - target.maxX));
		double depth = Math.max(0, Math.max(target.minZ - worker.maxZ, worker.minZ - target.maxZ));
		return horizontal * horizontal + depth * depth <= 0.25;
	}

	@Override public void tick() {
		if (!(worker.level() instanceof ServerLevel level) || !canContinueToUse()) return;
		if (order != null && !validTarget()) {
			if (target != null) releaseTarget();
			if (!select(level)) {
				ConductorData.get(level.getServer()).update(worker, state -> state.command(OrderType.NONE, null, worker.position()));
				return;
			}
		}
		worker.getLookControl().setLookAt(target);
		boolean inRange = target instanceof Remains remains ? worker.isWithinMeleeAttackRange(remains)
				: worker.distanceToSqr(target) <= 4;
		if (!inRange || !near(worker.getBoundingBox(), target.getBoundingBox())) {
			if (windup < WINDUP) {
				releaseTarget();
				return;
			}
			approach(level);
			return;
		}
		worker.getNavigation().stop();
		worker.getMoveControl().setWait();
		progressAt = level.getGameTime();
		replans = 0;
		if (EntitySkillCooldownClock.remaining(worker, aid == null ? SWEEP : REASSEMBLE) > 0) return;
		working = true;
		if (windup > 0) {
			windup--;
			if (windup == 0) worker.setAction(Sweeper.ACTION_CLEAR_LOOP);
			return;
		}
		if (target instanceof ItemEntity item) {
			var stack = item.getItem();
			stack.shrink(1);
			if (stack.isEmpty()) item.discard();
			worker.heal(2);
		} else if (target instanceof Remains corpse && !process(level, worker, corpse) && target == corpse) {
			releaseTarget();
		}
	}

	private void approach(ServerLevel level) {
		long now = level.getGameTime();
		var navigation = worker.getNavigation();
		if (worker.position().distanceToSqr(lastPosition) >= 0.1 * 0.1) {
			lastPosition = worker.position();
			progressAt = now;
		}
		if (target.position().distanceToSqr(targetPosition) >= 0.1 * 0.1) {
			targetPosition = target.position();
			destination = null;
			navigation.stop();
		}
		if (now - progressAt >= 40 || destination != null && worker.distanceToSqr(destination) <= 0.1 * 0.1) {
			failedApproach(now);
			return;
		}
		if (destination != null && direct(level, destination)) return;
		if (now < nextPath || destination != null && !navigation.isDone()) return;
		nextPath = now + 10;
		var bounds = target.getBoundingBox();
		var center = bounds.getCenter();
		double facing = Math.atan2(worker.getZ() - center.z, worker.getX() - center.x);
		double margin = worker.getBbWidth() / 2 + 0.25;
		for (int attempt = 0; attempt < 8; attempt++) {
			double angle = facing + nextSide * Math.PI / 4;
			nextSide = (nextSide + 1) % 8;
			double dx = Math.cos(angle);
			double dz = Math.sin(angle);
			double radius = Math.min((bounds.getXsize() / 2 + margin) / Math.abs(dx),
					(bounds.getZsize() / 2 + margin) / Math.abs(dz));
			var point = new Vec3(center.x + dx * radius, target.getY(), center.z + dz * radius);
			if (!safe(level, point)) continue;
			if (!direct(level, point)) {
				var path = navigation.createPath(BlockPos.containing(point), 0, 64);
				if (path == null || !path.canReach() || !navigation.moveTo(path, 1)) continue;
			}
			destination = point;
			return;
		}
		failedApproach(now);
	}

	private boolean safe(ServerLevel level, Vec3 point) {
		var bounds = worker.getBoundingBox().move(point.subtract(worker.position()));
		var support = new AABB(bounds.minX, bounds.minY - 0.1, bounds.minZ, bounds.maxX, bounds.minY, bounds.maxZ);
		return level.isLoaded(BlockPos.containing(point)) && level.getWorldBorder().isWithinBounds(bounds)
				&& level.noCollision(worker, bounds) && level.getBlockCollisions(worker, support).iterator().hasNext();
	}

	private boolean direct(ServerLevel level, Vec3 point) {
		var delta = point.subtract(worker.position());
		if (delta.lengthSqr() > 1.5 * 1.5) return false;
		int samples = Math.max(1, (int) Math.ceil(delta.length() / 0.25));
		for (int index = 1; index <= samples; index++) {
			if (!safe(level, worker.position().add(delta.scale(index / (double) samples)))) return false;
		}
		worker.getNavigation().stop();
		worker.getMoveControl().setWantedPosition(point.x, point.y, point.z, 1);
		return true;
	}

	private void failedApproach(long now) {
		worker.getNavigation().stop();
		worker.getMoveControl().setWait();
		destination = null;
		progressAt = now;
		if (++replans > 3) {
			skipped.add(target.getUUID());
			releaseTarget();
		}
	}

	static boolean process(ServerLevel level, Sweeper worker, Remains corpse) {
		if (!corpse.isAlive() || corpse.isRemoved() || worker.challenge() != null) return false;
		if (corpse.represents(Sweeper.TYPE.get())) {
			if (worker.biomass() < corpse.getMaxHealth() * 0.1F) return false;
			return corpse.getData(PROGRESS).process(level, worker, corpse);
		}
		float amount = Math.min(5, corpse.getHealth());
		corpse.setHealth(corpse.getHealth() - amount);
		worker.heal(amount);
		if (!corpse.isAlive()) corpse.discard();
		return corpse.isAlive();
	}
}
