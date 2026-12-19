package org.unitego.containment;

import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.combat.ResourceBreaks;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/// 同一遗骸上的协作进度。普通清道夫可互助，受控清道夫只与本队共享在途工作。
final class SweeperReassembly {
	private final Set<Sweeper> helpers = new HashSet<>();
	private String team;
	private UUID original;
	private float progress;
	private boolean reviving;

	boolean available(Sweeper worker, String group, Remains corpse) {
		if (reviving || !helpers.isEmpty() && !Objects.equals(team, group)) return false;
		float cost = corpse.getMaxHealth() * 0.1F;
		if (!(cost > 0) || worker.biomass() < cost) return false;
		if (original == null) {
			var snapshot = corpse.snapshot();
			if (snapshot.contains("Challenge")) return false;
			original = snapshot.read("UUID", UUIDUtil.CODEC).orElse(null);
		}
		if (original == null) return false;
		var server = worker.level().getServer();
		if (ConductorData.get(server).unit(original) != null) return false;
		for (var world : server.getAllLevels()) {
			if (world.getEntity(original) != null) return false;
		}
		return true;
	}

	void join(Sweeper worker, String group) {
		team = group;
		helpers.add(worker);
	}

	void leave(Sweeper worker) {
		helpers.remove(worker);
		if (helpers.isEmpty()) team = null;
	}

	private boolean helping(ServerLevel level, Sweeper worker, Remains corpse) {
		if (!helpers.contains(worker) || !worker.isAlive() || worker.isNoAi() || worker.challenge() != null
				|| worker.level() != level || level.getEntity(worker.getUUID()) != worker || ResourceBreaks.preventsCombat(worker)
				|| corpse.level() != level || level.getEntity(corpse.getUUID()) != corpse || corpse.isRemoved()) return false;
		if (team == null) return !ConductorOrders.assigned(worker);
		var current = ConductorData.get(level.getServer()).current(worker);
		return current != null && current.order() == OrderType.REASSEMBLE && team.equals(current.team());
	}

	boolean process(ServerLevel level, Sweeper worker, Remains corpse) {
		if (!helping(level, worker, corpse) || !available(worker, team, corpse)) return false;
		float required = corpse.getMaxHealth() * 0.5F;
		if (progress < required) {
			float before = corpse.getHealth();
			corpse.setHealth(before - Math.min(2, required - progress));
			progress += Math.max(0, before - corpse.getHealth());
		}
		if (progress < required) return corpse.isAlive();
		reviving = true;
		try {
			revive(level, worker, corpse);
		} finally {
			reviving = false;
		}
		return false;
	}

	private void revive(ServerLevel level, Sweeper worker, Remains corpse) {
		var revived = Sweeper.TYPE.get().create(level, EntitySpawnReason.LOAD);
		if (revived == null) return;
		var snapshot = corpse.snapshot();
		snapshot.remove("Passengers");
		snapshot.remove("active_effects");
		snapshot.remove("DeathTime");
		snapshot.remove("HurtTime");
		revived.load(TagValueInput.create(new ProblemReporter.Collector(), level.registryAccess(), snapshot));
		if (!original.equals(revived.getUUID()) || revived.challenge() != null) return;
		ConductorOrders.clearInheritedOrder(revived);
		float cost = revived.getMaxHealth() * 0.1F;
		if (!(cost > 0) || worker.biomass() < cost) return;
		revived.absSnapTo(corpse.getX(), corpse.getY(), corpse.getZ(), corpse.getYRot(), corpse.getXRot());
		revived.setDeltaMovement(Vec3.ZERO);
		revived.fallDistance = 0;
		revived.clearFire();
		revived.setTicksFrozen(0);
		revived.setAirSupply(revived.getMaxAirSupply());
		revived.setHealth(cost);
		if (!level.addFreshEntity(revived)) return;
		// 加入事件可以同步释放施救者或更换命令。只回收本次生成的实例，保留遗骸和进度供重试。
		if (level.getEntity(original) != revived || !helping(level, worker, corpse) || worker.biomass() < cost
				|| team != null && !ConductorData.get(level.getServer()).join(revived, team)) {
			revived.discard();
			return;
		}
		worker.setBiomass(worker.biomass() - cost);
		corpse.discard();
	}
}
