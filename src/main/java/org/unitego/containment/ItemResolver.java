package org.unitego.containment;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Optional;

@FunctionalInterface
interface ItemResolver {
	Optional<Holder<Item>> resolve(Identifier id);

	static ItemResolver from(HolderLookup.Provider registries) {
		var items = registries.lookupOrThrow(Registries.ITEM);
		return id -> items.get(ResourceKey.create(Registries.ITEM, id)).filter(holder -> holder.value() != Items.AIR)
				.map(holder -> holder);
	}
}
