package org.unitego.containment;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;

final class Manufacturing {
	record Plan(Map<Integer, Integer> costs, int destination, ItemStack result) {
		void apply(Inventory inventory) {
			costs.forEach(inventory::removeItem);
			inventory.setItem(destination, result);
			inventory.setChanged();
		}
	}

	static Optional<Plan> plan(ResearchBlueprint recipe, ItemResolver items, IntFunction<ItemStack> stacks, int slots, int inventoryLimit) {
		var output = items.resolve(recipe.output());
		if (output.isEmpty() || !recipe.enabled() || inventoryLimit <= 0) return Optional.empty();
		var needed = new HashMap<Item, Long>();
		for (var material : recipe.ingredients()) {
			var item = items.resolve(material.item());
			if (item.isEmpty()) return Optional.empty();
			needed.merge(item.get().value(), (long) material.count(), Math::addExact);
		}
		var costs = new LinkedHashMap<Integer, Integer>();
		var result = new ItemStack(output.get());
		int limit = Math.min(inventoryLimit, result.getMaxStackSize());
		int empty = -1;
		int merge = -1;
		for (int slot = 0; slot < slots; slot++) {
			var stack = stacks.apply(slot);
			long outstanding = needed.getOrDefault(stack.getItem(), 0L);
			int used = (int) Math.min(stack.getCount(), outstanding);
			if (used > 0) {
				costs.put(slot, used);
				if (outstanding == used) needed.remove(stack.getItem());
				else needed.put(stack.getItem(), outstanding - used);
			}
			int remaining = stack.getCount() - used;
			if (remaining == 0) {
				if (empty < 0) empty = slot;
			} else if (merge < 0 && remaining < limit && ItemStack.isSameItemSameComponents(stack, result)) {
				merge = slot;
				result.setCount(remaining + 1);
			}
		}
		if (!needed.isEmpty() || merge < 0 && empty < 0) return Optional.empty();
		return Optional.of(new Plan(Map.copyOf(costs), merge < 0 ? empty : merge, result));
	}
}
