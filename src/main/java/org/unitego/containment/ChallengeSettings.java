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
	private final EnumMap<Mode, ChallengeRules> rules = new EnumMap<>(Mode.class);

	ChallengeSettings() { super("challenges", ChallengeRules.CODEC); }

	static ChallengeRules get(MinecraftServer server, Mode mode) {
		return server.getServerResources().managers().getListener(KEY).rules.get(mode);
	}

	@Override protected void apply(Map<Identifier, ChallengeRules> data, ResourceManager resources, ProfilerFiller profiler) {
		var event = NeoForge.EVENT_BUS.post(new ChallengeRules.Configure());
		for (var mode : Mode.values()) rules.put(mode, data.getOrDefault(mode.id, event.get(mode)));
	}
}
