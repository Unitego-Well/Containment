package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.FacilityRules;

import java.util.Map;

final class FacilitySettings extends RuleFiles<FacilityRules> {
	static final ListenerKey<FacilitySettings> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "facility_rules"));
	private static final Identifier DEFAULT = Identifier.parse("lobecorp:default");
	private FacilityRules rules = FacilityRules.DEFAULT;
	FacilitySettings() { super("facility_rules", FacilityRules.CODEC); }

	static FacilityRules get(MinecraftServer server) {
		return server.getServerResources().managers().getListener(KEY).rules;
	}

	@Override protected void apply(Map<Identifier, FacilityRules> data, ResourceManager resources, ProfilerFiller profiler) {
		var defaults = NeoForge.EVENT_BUS.post(new FacilityRules.Configure()).rules();
		rules = data.getOrDefault(DEFAULT, defaults);
	}
}
