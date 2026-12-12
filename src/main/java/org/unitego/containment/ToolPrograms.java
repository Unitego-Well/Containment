package org.unitego.containment;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Binding;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Context;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Phase;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.ToolProgram.Mode;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ToolPrograms extends RuleFiles<ToolProgram> {
	static final ListenerKey<ToolPrograms> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "tool_programs"));
	private record Lease(StationNode.Link core, UUID facility, long shift, long version, long start, ToolProgram rule) {}
	private final Map<UUID, Lease> leases = new HashMap<>();
	private Map<Identifier, Binding> effects = Map.of();
	private Map<Identifier, ToolProgram> programs = Map.of();

	ToolPrograms() { super("tool_programs", ToolProgram.CODEC); }

	static ToolPrograms current(MinecraftServer server) { return server.getServerResources().managers().getListener(KEY); }
	ToolProgram get(Identifier species) { return programs.get(species); }
	Set<Identifier> species() { return programs.keySet(); }

	@Override
	protected void apply(Map<Identifier, ToolProgram> data, ResourceManager manager, ProfilerFiller profiler) {
		var event = NeoForge.EVENT_BUS.post(new GatherToolProgramsEvent());
		var merged = new HashMap<>(event.defaults());
		merged.putAll(data);
		var bindings = event.effects();
		merged.values().removeIf(rule -> !rule.enabled() || rule.effect().isPresent()
				&& rule.effect().map(bindings::get).filter(binding -> binding.mode() == rule.mode()).isEmpty());
		programs = Map.copyOf(merged);
		effects = bindings;
	}

	boolean held(ServerPlayer actor, StationNode node) {
		var lease = leases.get(actor.getUUID());
		return lease != null && lease.core.equals(node.link()) && node.version() == lease.version;
	}

	boolean use(ServerPlayer actor, StationNode node, boolean returning) {
		var server = actor.level().getServer();
		var owner = actor.getUUID();
		var ledger = FacilityLedger.get(server);
		if (!owner.equals(node.owner()) || node.claim() == null || !ledger.active(owner, node.facility())) return false;
		var claim = node.claim();
		var rule = get(claim.species());
		var lease = leases.get(owner);
		long now = server.overworld().getGameTime();
		long shift = ledger.shiftRevision(node.facility());
		if (rule == null || returning != (lease != null) || lease != null && (!held(actor, node) || lease.shift != shift
				|| now <= lease.start || now - lease.start >= rule.duration())) return false;
		var room = FacilityRoom.scan(actor.level(), node);
		if (room == null || room.open() || !claim.present(actor.level(), room)
				|| rule.mode() == Mode.CHANNELLED && !room.inside(actor.blockPosition())) return false;
		var subject = (LivingEntity) actor.level().getEntity(claim.entity());
		var state = subject.getPersistentData();
		if (state.getLongOr("containment:used", -1) == now) return false;
		state.putLong("containment:used", now);
		if (!returning && rule.mode() != Mode.INSTANT) {
			if (!invoke(rule, new Context(actor, node.facility(), subject, Phase.START, 0))) return false;
			leases.put(owner, new Lease(node.link(), node.facility(), shift, node.version(), now, rule));
			return true;
		}
		if (returning) leases.remove(owner);
		if (!invoke(rule, new Context(actor, node.facility(), subject, Phase.FINISH, returning ? now - lease.start : 0))) return false;
		if (rule.heal() > 0) actor.heal(rule.heal());
		ledger.observe(owner, node.facility(), claim.species());
		return true;
	}

	private boolean invoke(ToolProgram rule, Context context) {
		try {
			return rule.effect().isEmpty() || effects.get(rule.effect().get()).effect().apply(context);
		} catch (RuntimeException failure) {
			LogUtils.getLogger().error("Tool effect failed for {} during {}", rule.effect(), context.phase(), failure);
			return false;
		}
	}

	void tick(MinecraftServer server) {
		if (leases.isEmpty()) return;
		var ledger = FacilityLedger.get(server);
		long now = server.overworld().getGameTime();
		leases.entrySet().removeIf(entry -> {
			var owner = entry.getKey();
			var lease = entry.getValue();
			var actor = server.getPlayerList().getPlayer(owner);
			if (actor == null || !actor.isAlive() || actor.isSpectator() || !ledger.active(owner, lease.facility)
					|| lease.shift != ledger.shiftRevision(lease.facility)) return true;
			var node = lease.core.resolve(actor.level(), owner);
			if (node == null || node.version() != lease.version || node.claim() == null
					|| !(actor.level().getEntity(node.claim().entity()) instanceof LivingEntity subject) || !subject.isAlive()) return true;
			long elapsed = now - lease.start;
			if (elapsed < 0 || elapsed >= lease.rule.duration()) {
				invoke(lease.rule, new Context(actor, lease.facility, subject, Phase.EXPIRE, elapsed));
				return true;
			}
			if (lease.rule.mode() == Mode.CHANNELLED && elapsed % 10 == 0) {
				var room = FacilityRoom.scan(actor.level(), node);
				if (room == null || room.open() || !room.inside(actor.blockPosition()) || !node.claim().present(actor.level(), room)) return true;
			}
			return !invoke(lease.rule, new Context(actor, lease.facility, subject, Phase.TICK, elapsed));
		});
	}
}
