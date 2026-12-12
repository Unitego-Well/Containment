package org.unitego.containment;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.GatherBlueprintsEvent;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

final class Blueprints extends RuleFiles<ResearchBlueprint> {
	static final ListenerKey<Blueprints> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "blueprints"));
	private Map<Identifier, Map<Identifier, ResearchBlueprint>> bySpecies = Map.of();

	Blueprints() {
		super("blueprints", ResearchBlueprint.CODEC);
	}

	@Override
	protected void apply(Map<Identifier, ResearchBlueprint> data, ResourceManager manager, ProfilerFiller profiler) {
		var defaults = NeoForge.EVENT_BUS.post(new GatherBlueprintsEvent()).defaults();
		bySpecies = compile(defaults, data, id -> BuiltInRegistries.ITEM.getOptional(id).filter(item -> item != Items.AIR).isPresent());
	}

	static Map<Identifier, Map<Identifier, ResearchBlueprint>> compile(Map<Identifier, ResearchBlueprint> defaults,
	                                                                Map<Identifier, ResearchBlueprint> data,
	                                                                Predicate<Identifier> available) {
		var recipes = new TreeMap<>(defaults);
		recipes.putAll(data);
		var index = new HashMap<Identifier, Map<Identifier, ResearchBlueprint>>();
		recipes.forEach((id, recipe) -> {
			if (recipe.enabled() && available.test(recipe.output())
					&& recipe.ingredients().stream().allMatch(material -> available.test(material.item()))) {
				index.computeIfAbsent(recipe.species(), ignored -> new LinkedHashMap<>()).put(id, recipe);
			}
		});
		index.replaceAll((species, values) -> Collections.unmodifiableMap(values));
		return Map.copyOf(index);
	}

	static Map<Identifier, ResearchBlueprint> forSpecies(MinecraftServer server, Identifier species) {
		return server.getServerResources().managers().getListener(KEY).bySpecies.getOrDefault(species, Map.of());
	}
}
