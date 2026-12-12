package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.GatherWorkProgramsEvent;
import org.unitego.seedoflight.api.containment.WorkProgram;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

final class WorkPrograms extends RuleFiles<WorkProgram> {
	static final ListenerKey<WorkPrograms> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "work_programs"));
	private Map<Identifier, WorkProgram> programs = Map.of();
	final WorkQueue queue = new WorkQueue();
	final StationDialogs dialogs = new StationDialogs();
	final ConductorPanel conductor = new ConductorPanel();

	WorkPrograms() { super("work_programs", WorkProgram.CODEC); }

	static WorkPrograms current(MinecraftServer server) {
		return server.getServerResources().managers().getListener(KEY);
	}

	@Override
	protected void apply(Map<Identifier, WorkProgram> data, ResourceManager manager, ProfilerFiller profiler) {
		var defaults = NeoForge.EVENT_BUS.post(new GatherWorkProgramsEvent()).defaults();
		var merged = new HashMap<>(defaults);
		merged.putAll(data);
		merged.values().removeIf(program -> !program.enabled());
		programs = Map.copyOf(merged);
	}

	WorkProgram get(Identifier species) { return programs.get(species); }
	Set<Identifier> species() { return programs.keySet(); }
}
