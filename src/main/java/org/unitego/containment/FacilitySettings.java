package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.FacilityRules;

import java.util.Map;
import java.util.Optional;

final class FacilitySettings extends RuleFiles<FacilityRules> {
	static final ListenerKey<FacilitySettings> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "facility_rules"));
	private static final Identifier DEFAULT = Identifier.parse("lobecorp:default");
	private FacilityRules override;
	FacilitySettings() { super("facility_rules", FacilityRules.CODEC); }

	static FacilitySettings get(MinecraftServer server) {
		return server.getServerResources().managers().getListener(KEY);
	}

	private FacilityRules rules() { return override != null ? override : FacilityRules.DEFAULT; }
	int hireEmeralds() { return rules().hireEmeralds(); }
	int exchangeEmeralds() { return rules().exchangeEmeralds(); }
	int echoShards() { return rules().echoShards(); }
	int suppressorCooldown() { return rules().suppressorCooldown(); }
	int conversionEnergy() { return rules().conversionEnergy(); }
	Optional<ResourceKey<LootTable>> lootTable() { return rules().lootTable(); }

	// 首次资源重载早于服务器配置加载。TOML 允许 1 至 19 刻，不能套用数据包的 20 刻下限。
	int meltdownInterval() { return override != null ? override.meltdownInterval() : ContainmentConfig.meltdownInterval(); }
	int meltdownDuration() { return override != null ? override.meltdownDuration() : ContainmentConfig.meltdownDuration(); }
	int extractEnergy() { return override != null ? override.extractEnergy() : ContainmentConfig.extractionCost(); }
	int relocationCooldown() { return override != null ? override.relocationCooldown() : ContainmentConfig.migrationCooldown(); }

	FacilityRules.Incidents incidents() {
		if (override != null) return override.incidents();
		var defaults = FacilityRules.Incidents.DEFAULT;
		int penalty = ContainmentConfig.meltdownPenalty();
		if (penalty == defaults.meltdownPenalty()) return defaults;
		return new FacilityRules.Incidents(defaults.birdResearch(), defaults.blessingLimit(), defaults.swanCooldown(), defaults.swanDamage(), penalty);
	}

	@Override protected void apply(Map<Identifier, FacilityRules> data, ResourceManager resources, ProfilerFiller profiler) {
		var event = NeoForge.EVENT_BUS.post(new FacilityRules.Configure());
		override = data.getOrDefault(DEFAULT, event.hasOverride() ? event.rules() : null);
	}
}
