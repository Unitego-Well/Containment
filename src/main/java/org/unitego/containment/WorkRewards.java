package org.unitego.containment;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.GatherWorkRewardsEvent;
import org.unitego.seedoflight.api.containment.GatherWorkRewardsEvent.Handler;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;
import org.unitego.seedoflight.api.containment.WorkReward;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class WorkRewards extends RuleFiles<WorkReward> {
	static final ListenerKey<WorkRewards> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "work_rewards"));
	private Map<Identifier, List<Handler>> bySpecies = Map.of();

	WorkRewards() {
		super("work_rewards", WorkReward.CODEC);
	}

	@Override
	protected void apply(Map<Identifier, WorkReward> data, ResourceManager manager, ProfilerFiller profiler) {
		var javaRules = NeoForge.EVENT_BUS.post(new GatherWorkRewardsEvent());
		bySpecies = compile(javaRules, data);
	}

	static Map<Identifier, List<Handler>> compile(GatherWorkRewardsEvent javaRules, Map<Identifier, WorkReward> data) {
		var rules = new HashMap<>(javaRules.defaults());
		rules.putAll(data);
		var handlers = new TreeMap<>(javaRules.callbacks());
		rules.forEach((id, rule) -> {
			if (rule.chance() == 0) {
				handlers.remove(id);
				return;
			}
			var pool = new RewardPool<>(rule, entry -> BuiltInRegistries.ITEM.getOptional(entry.item())
					.filter(item -> item != Items.AIR).map(item -> {
						var stack = new ItemStack(item, entry.count());
						if (stack.getCount() > stack.getMaxStackSize()) {
							throw new IllegalArgumentException("Stack limit exceeded in " + id + ": " + entry.item());
						}
						return stack;
					}));
			handlers.put(id, new GatherWorkRewardsEvent.Callback(rule.species(), (context, output) ->
					pool.draw(context.workType(), context.positiveRatio(), context.worker().getRandom()).ifPresent(output)));
		});
		var index = new HashMap<Identifier, List<Handler>>();
		handlers.values().forEach(callback -> index.computeIfAbsent(callback.species(), ignored -> new ArrayList<>())
				.add(callback.handler()));
		index.replaceAll((species, list) -> List.copyOf(list));
		return Map.copyOf(index);
	}

	void grant(WorkCompletedEvent event) {
		var context = event.context();
		for (var handler : bySpecies.getOrDefault(context.species(), List.of())) {
			handler.grant(context, event::grant);
		}
	}
}
