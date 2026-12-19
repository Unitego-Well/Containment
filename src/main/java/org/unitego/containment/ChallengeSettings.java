package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

import java.util.EnumMap;
import java.util.Map;

final class ChallengeSettings extends RuleFiles<ChallengeRules> {
	static final ListenerKey<ChallengeSettings> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "challenges"));
	private final EnumMap<Mode, ChallengeRules> overrides = new EnumMap<>(Mode.class);

	ChallengeSettings() { super("challenges", ChallengeRules.CODEC); }

	static ChallengeRules get(MinecraftServer server, Mode mode) {
		var rules = server.getServerResources().managers().getListener(KEY).overrides.get(mode);
		if (rules != null) return rules;
		var defaults = mode.defaults;
		if (mode != Mode.ORDEAL) return defaults;
		boolean enabled = ContainmentConfig.meltdownOrdeals();
		int threshold = ContainmentConfig.ordealThreshold();
		if (enabled == defaults.enabled() && threshold == defaults.meltdownThreshold()) return defaults;
		return new ChallengeRules(enabled, defaults.duration(), defaults.width(), defaults.quota(), defaults.multiplier(),
				defaults.reinforceTicks(), threshold, defaults.echoShards(), defaults.lootTable());
	}

	@Override protected void apply(Map<Identifier, ChallengeRules> data, ResourceManager resources, ProfilerFiller profiler) {
		var event = NeoForge.EVENT_BUS.post(new ChallengeRules.Configure());
		overrides.clear();
		for (var mode : Mode.values()) {
			if (data.containsKey(mode.id)) overrides.put(mode, data.get(mode.id));
			else if (event.hasOverride(mode)) overrides.put(mode, event.get(mode));
		}
	}
}
