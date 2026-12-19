package org.unitego.containment.conductor;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.containment.Employee;

import java.util.UUID;

public final class ConductorOrders {
	private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
			DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "lobecorp");
	static final DeferredHolder<AttachmentType<?>, AttachmentType<ConductorUnitData>> UNIT =
			ATTACHMENTS.register("conductor_control_unit", () -> AttachmentType.serializable(ConductorUnitData::new).build());

	public static void init(IEventBus bus) {
		ATTACHMENTS.register(bus);
		NeoForge.EVENT_BUS.addListener(ConductorOrders::join);
		NeoForge.EVENT_BUS.addListener(ConductorOrders::leave);
		NeoForge.EVENT_BUS.addListener(ConductorOrders::tick);
	}

	public static boolean assigned(Mob mob) { return mob.hasData(UNIT); }

	public static boolean controllable(Mob mob) {
		return mob.isAlive() && !mob.isRemoved() && !mob.isNoAi() && !(mob instanceof Employee employee && employee.onDuty())
				&& (!(mob instanceof CombatParticipant combatant) || combatant.acceptsConductorControl());
	}

	static boolean accept(Mob mob, ConductorData.Unit order) {
		if (!(mob.level() instanceof ServerLevel level) || !controllable(mob)) return false;
		if (!Double.isFinite(order.x()) || !Double.isFinite(order.y()) || !Double.isFinite(order.z())
				|| !Double.isFinite(order.movementSpeed())) return false;
		switch (order.order()) {
			case NONE, MOVE, RETURN -> {
				mob.setTarget(null);
				mob.getNavigation().stop();
			}
			case ATTACK -> {
				if (order.target().isEmpty()) return false;
				var target = level.getEntity(UUID.fromString(order.target()));
				if (!(target instanceof LivingEntity living)
						|| !ConductorData.get(level.getServer()).canTarget(mob, living)) return false;
				mob.getNavigation().stop();
				mob.setTarget(living);
			}
			default -> { return false; }
		}
		mob.getData(UNIT).read(order);
		return true;
	}

	static void release(Mob mob) {
		if (mob.removeData(UNIT) != null) {
			mob.getNavigation().stop();
			mob.setTarget(null);
		}
	}

	private static void join(EntityJoinLevelEvent event) {
		if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof Mob mob && mob.hasData(UNIT)) {
			ConductorData.get(level.getServer()).attach(mob);
		}
	}

	private static void leave(EntityLeaveLevelEvent event) {
		if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof Mob mob && mob.hasData(UNIT)) {
			var reason = mob.getRemovalReason();
			ConductorData.get(level.getServer()).detach(mob, reason != null && reason.shouldDestroy());
		}
	}

	private static void tick(EntityTickEvent.Post event) {
		if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)
				|| !mob.hasData(UNIT) || !controllable(mob)) return;
		var state = mob.getData(UNIT);
		if (state.order == ConductorData.OrderType.ATTACK && mob.tickCount % 10 == 0) {
			var data = ConductorData.get(level.getServer());
			if (state.target != null && level.getEntity(state.target) instanceof LivingEntity target && data.canTarget(mob, target)) {
				if (mob.getTarget() != target) mob.setTarget(target);
			} else {
				mob.setTarget(null);
				mob.getNavigation().stop();
				state.command(ConductorData.OrderType.NONE, null, mob.position());
				state.moveResult = ConductorData.MoveResult.CANCELED;
				data.commit(mob);
			}
			return;
		}
		if (state.order != ConductorData.OrderType.MOVE && state.order != ConductorData.OrderType.RETURN) return;
		var position = state.destination;
		boolean arrived = mob.position().distanceToSqr(position) <= 0.35 * 0.35;
		if (!arrived) {
			if (mob.tickCount % 10 != 0) return;
			double speed = state.movementSpeed > 0 ? state.movementSpeed : 1;
			if (mob.getNavigation().moveTo(position.x, position.y, position.z, speed)) return;
		}
		mob.getNavigation().stop();
		state.command(ConductorData.OrderType.NONE, null, mob.position());
		state.moveResult = arrived ? ConductorData.MoveResult.ARRIVED : ConductorData.MoveResult.UNREACHABLE;
		ConductorData.get(level.getServer()).commit(mob);
	}
}
