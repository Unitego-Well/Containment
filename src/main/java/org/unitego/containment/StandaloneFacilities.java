package org.unitego.containment;

import com.mojang.logging.LogUtils;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;
import org.unitego.seedoflight.api.containment.WorkContext;
import org.unitego.seedoflight.api.containment.WorkModifiersEvent;
import org.unitego.seedoflight.api.containment.WorkProgram;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

final class StandaloneFacilities implements FacilityService {
	private static final Logger LOGGER = LogUtils.getLogger();
	private final MinecraftServer server;

	StandaloneFacilities(MinecraftServer server) { this.server = server; }

	private void requireServerThread() {
		if (!server.isSameThread() || server.isStopped()) throw new IllegalStateException("Inactive facility server");
	}

	private boolean eligible(ServerPlayer player) {
		requireServerThread();
		return player.isAlive() && !player.isSpectator() && server.getPlayerList().getPlayer(player.getUUID()) == player;
	}

	@Override
	public UUID create(ServerPlayer supervisor) {
		if (!eligible(supervisor)) throw new IllegalArgumentException("Supervisor must be online and alive");
		return FacilityLedger.get(server).create(supervisor.getUUID());
	}

	@Override
	public double deathAttributePenalty() {
		return ContainmentConfig.deathAttributePenalty();
	}

	@Override
	public boolean beginShift(ServerPlayer supervisor, UUID facility, long target) {
		return eligible(supervisor) && FacilityLedger.get(server).begin(supervisor.getUUID(), facility, target,
				server.overworld().getGameTime(), FacilitySettings.get(server).meltdownInterval(), supervisor.level());
	}

	@Override
	public boolean settleShift(ServerPlayer supervisor, UUID facility) {
		if (!eligible(supervisor) || !FacilityLedger.get(server).settle(supervisor.getUUID(), facility)) return false;
		WorkPrograms.current(server).queue.cancelFacility(facility);
		return true;
	}

	@Override
	public boolean terminateShift(ServerPlayer supervisor, UUID facility, long balancePenalty) {
		if (!eligible(supervisor)) return false;
		var ledger = FacilityLedger.get(server);
		if (!ledger.terminate(supervisor.getUUID(), facility, balancePenalty)) return false;
		var incidents = ledger.incidents(facility);
		incidents.recallAll(server.overworld().getGameTime() + IncidentBook.REVIVAL_TICKS);
		ledger.recallRemoved(server, facility);
		incidents.purgeLoaded(server, facility);
		WorkPrograms.current(server).queue.cancelFacility(facility);
		return true;
	}

	@Override
	public Optional<Progress> progress(ServerPlayer supervisor, UUID facility, Identifier species) {
		if (!eligible(supervisor)) return Optional.empty();
		return FacilityLedger.get(server).progress(supervisor.getUUID(), facility, species);
	}

	@Override
	public Optional<WorkProgram> program(Identifier species) {
		requireServerThread();
		return Optional.ofNullable(WorkPrograms.current(server).get(species));
	}

	@Override
	public Optional<ToolProgram> tool(Identifier species) {
		requireServerThread();
		return Optional.ofNullable(ToolPrograms.current(server).get(species));
	}

	@Override
	public boolean start(ServerPlayer supervisor, LivingEntity worker, Assignment assignment, Site site) {
		if (!eligible(supervisor) || !worker.isAlive() || worker.isSpectator() || worker.level() != supervisor.level()
				|| worker instanceof ServerPlayer && worker != supervisor) return false;
		if (worker instanceof Employee employee && (supervisor.level().getEntity(employee.getUUID()) != employee
				|| employee.onDuty() || !employee.canWork(supervisor.getUUID(), assignment.facility()))) return false;
		var resources = WorkPrograms.current(server);
		var program = resources.get(assignment.species());
		var ledger = FacilityLedger.get(server);
		if (program == null || !program.preferences().containsKey(assignment.workType())
				|| !ledger.active(supervisor.getUUID(), assignment.facility())) return false;
		var initial = site.validate(worker, assignment.unit(), assignment.claimVersion());
		if (initial != SiteStatus.ACTIVE && !(site instanceof StationWork && initial == SiteStatus.PAUSED)) return false;
		var session = new WorkQueue.Session(supervisor.getUUID(), worker.getUUID(), worker.level().dimension(), assignment, program, site);
		return resources.queue.start(ledger, session, initial == SiteStatus.PAUSED);
	}

	@Override
	public boolean cancel(ServerPlayer supervisor, UUID facility, UUID unit) {
		return eligible(supervisor) && WorkPrograms.current(server).queue.cancel(supervisor.getUUID(), facility, unit);
	}

	@Override
	public Optional<WorkStatus> status(ServerPlayer supervisor, UUID facility, UUID unit) {
		if (!eligible(supervisor)) return Optional.empty();
		return WorkPrograms.current(server).queue.status(supervisor.getUUID(), facility, unit);
	}

	@Override
	public boolean unlock(ServerPlayer supervisor, UUID facility, Identifier species, Identifier stage) {
		if (!eligible(supervisor)) return false;
		var program = WorkPrograms.current(server).get(species);
		var ledger = FacilityLedger.get(server);
		if (program != null) return ledger.unlock(supervisor.getUUID(), facility, species, program, stage);
		return tool(species).filter(rule -> ledger.unlock(supervisor.getUUID(), facility, species, rule.stages(), stage)).isPresent();
	}

	@Override
	public Map<Identifier, ResearchBlueprint> available(ServerPlayer supervisor, UUID facility, Identifier species) {
		if (!eligible(supervisor) || program(species).isEmpty()) return Map.of();
		var ledger = FacilityLedger.get(server);
		var available = new LinkedHashMap<Identifier, ResearchBlueprint>();
		Blueprints.forSpecies(server, species).forEach((id, recipe) -> {
			if (ledger.unlocked(supervisor.getUUID(), facility, id, recipe)) available.put(id, recipe);
		});
		return Collections.unmodifiableMap(available);
	}

	@Override
	public boolean manufacture(ServerPlayer supervisor, UUID facility, Identifier id, ResearchBlueprint expected) {
		if (!eligible(supervisor) || program(expected.species()).isEmpty()) return false;
		var recipe = Blueprints.forSpecies(server, expected.species()).get(id);
		if (!expected.equals(recipe)) return false;
		var inventory = supervisor.getInventory();
		var items = server.getServerResources().managers().getListener(Blueprints.KEY).items;
		var plan = Manufacturing.plan(recipe, items, inventory::getItem, Inventory.INVENTORY_SIZE, inventory.getMaxStackSize());
		if (plan.isEmpty() || !FacilityLedger.get(server).spend(supervisor.getUUID(), facility, id, recipe)) return false;
		plan.get().apply(inventory);
		return true;
	}

	static void tick(ServerTickEvent.Post event) {
		var server = event.getServer();
		var programs = WorkPrograms.current(server);
		ToolPrograms.current(server).tick(server);
		if (server.getTickCount() % 20 == 0) {
			LegacyDeliveries.tick(server);
			FacilityLedger.get(server).deliverRecoveries(server);
		}
		if (server.getTickCount() % 200 == 0) {
			programs.dialogs.expire(server.getTickCount());
			programs.conductor.expire(server.getTickCount());
		}
		var queue = programs.queue;
		if (queue.empty()) return;
		var ledger = FacilityLedger.get(server);
		for (var session : queue.sessions()) {
			if (!queue.current(session)) continue;
			var level = server.getLevel(session.dimension);
			if (level == null || !(level.getEntity(session.worker) instanceof LivingEntity worker)
					|| !worker.isAlive() || worker.isSpectator()
					|| worker instanceof Employee employee && !employee.canWork(session.supervisor, session.assignment.facility())
					|| worker instanceof ServerPlayer && server.getPlayerList().getPlayer(session.worker) != worker) {
				queue.remove(session);
				continue;
			}
			var assignment = session.assignment;
			try {
				if (session.refreshModifiers()) {
					var modifiers = NeoForge.EVENT_BUS.post(new WorkModifiersEvent(worker, assignment));
					if (!queue.current(session)) continue;
					session.adjust(modifiers.speed(), modifiers.success());
				}
				double speed = attribute(worker, CombatAttributes.WORK_SPEED) + session.speedBonus();
				var status = session.site instanceof StationWork station
						? station.validate(worker, assignment.unit(), assignment.claimVersion(), session.finishing(speed))
						: Objects.requireNonNull(session.site.validate(worker, assignment.unit(), assignment.claimVersion()));
				if (status == SiteStatus.ACTIVE && session.site instanceof StationWork) ledger.clearDeadline(assignment.facility(), assignment.unit());
				boolean completed = queue.tick(ledger, session, status, speed,
						attribute(worker, CombatAttributes.WORK_SUCCESS) + session.successBonus(), worker.getRandom(), worker);
				if (session.site instanceof StationWork && worker instanceof ServerPlayer player) {
					if (!queue.current(session)) StationDialogs.notify(player, completed ? "success" : status == SiteStatus.LEFT ? "left" : "stopped");
					else if (server.getTickCount() % 20 == 0) {
						player.sendSystemMessage(StationDialogs.text(status == SiteStatus.PAUSED ? "paused" : "working",
								session.positive(), session.negative(), session.program.boxes()), true);
					}
				}
				if (!completed) continue;
				var context = new WorkContext(level, worker, session.supervisor, assignment.species(),
						assignment.workType(), session.positive(), session.program.boxes());
				WorkCompletedEvent.post(context, stack -> deliver(level, worker, session.supervisor, stack));
			} catch (RuntimeException failure) {
				queue.remove(session);
				LOGGER.error("Work callback failed for {} at unit {}", assignment.species(), assignment.unit(), failure);
			}
		}
	}

	private static double attribute(LivingEntity worker, Holder<Attribute> attribute) {
		var value = worker.getAttribute(attribute);
		return value == null ? 0 : value.getValue();
	}

	private static void deliver(ServerLevel level, LivingEntity worker, UUID supervisor, ItemStack stack) {
		var recipient = level.getServer().getPlayerList().getPlayer(supervisor);
		if (recipient != null) {
			recipient.getInventory().add(stack);
			if (stack.isEmpty()) return;
		}
		var drop = new ItemEntity(level, worker.getX(), worker.getY(), worker.getZ(), stack);
		drop.setDefaultPickUpDelay();
		drop.setTarget(supervisor);
		if (!level.addFreshEntity(drop)) LOGGER.warn("Unable to deliver work reward {} to {}", stack, supervisor);
	}
}
