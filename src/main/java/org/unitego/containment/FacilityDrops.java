package org.unitego.containment;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

import java.util.Optional;

final class FacilityDrops {
	private FacilityDrops() {}

	static void add(LivingDropsEvent event, ServerLevel level, Optional<ResourceKey<LootTable>> table, int shards) {
		if (table.isPresent()) {
			event.getEntity().dropFromLootTable(level, event.getSource(), event.isRecentlyHit(), table.get(),
					stack -> append(event, level, stack));
		} else if (shards > 0) {
			append(event, level, new ItemStack(FacilityBlocks.ECHO.get(), shards));
		}
	}

	private static void append(LivingDropsEvent event, ServerLevel level, ItemStack stack) {
		if (stack.isEmpty()) return;
		var subject = event.getEntity();
		event.getDrops().add(new ItemEntity(level, subject.getX(), subject.getY(), subject.getZ(), stack));
	}
}
