package org.unitego.containment;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.component.TypedEntityData;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.combat.DangerRating;
import org.unitego.seedoflight.api.combat.DangerRating.Grade;
import org.unitego.seedoflight.api.combat.EquipmentComponents;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VioletDangerTest {
	@Test void bothVioletTypesDeclareTheirOriginalGradesWithoutRatingOtherMobs() {
		assertEquals(Grade.TETH, DangerRating.get(Violet.FRUIT.get()).orElseThrow());
		assertEquals(Grade.HE, DangerRating.get(Violet.SHRINE.get()).orElseThrow());
		assertTrue(DangerRating.get(EntityType.COW).isEmpty());
	}

	@Test void droppedEggFollowsItsActualTypeUnlessTheStackOverridesIt() {
		var egg = BuiltInRegistries.ITEM.getOptional(Violet.FRUIT.getId().withSuffix("_spawn_egg")).orElseThrow();
		assertInstanceOf(SpawnEggItem.class, egg);
		var stack = new ItemStack(Holder.direct(egg));
		var dropped = mock(ItemEntity.class);
		when(dropped.getItem()).thenReturn(stack);
		assertTrue(DangerRating.get(dropped).isEmpty());
		stack.set(DataComponents.ENTITY_DATA, TypedEntityData.of(Violet.FRUIT.get(), new CompoundTag()));
		assertEquals(Grade.TETH, DangerRating.get(dropped).orElseThrow());
		stack.set(EquipmentComponents.DANGER_LEVEL.get(), "WaW");
		stack.set(DataComponents.ENTITY_DATA, TypedEntityData.of(Violet.SHRINE.get(), new CompoundTag()));
		assertEquals(Grade.WAW, DangerRating.get(dropped).orElseThrow());
		stack.set(EquipmentComponents.DANGER_LEVEL.get(), "unknown");
		assertTrue(DangerRating.get(dropped).isEmpty());
		stack.remove(EquipmentComponents.DANGER_LEVEL.get());
		assertEquals(Grade.HE, DangerRating.get(dropped).orElseThrow());
		stack.set(DataComponents.ENTITY_DATA, TypedEntityData.of(EntityType.COW, new CompoundTag()));
		assertTrue(DangerRating.get(dropped).isEmpty());
	}

	@Test void onlySpawnEggsInheritTheTypeAndOrdinaryItemsKeepExplicitGrades() {
		var stack = new ItemStack(Holder.direct(Items.STICK));
		stack.set(DataComponents.ENTITY_DATA, TypedEntityData.of(Violet.FRUIT.get(), new CompoundTag()));
		assertTrue(DangerRating.get(stack).isEmpty());
		stack.set(EquipmentComponents.DANGER_LEVEL.get(), "zayin");
		assertEquals(Grade.ZAYIN, DangerRating.get(stack).orElseThrow());
		assertTrue(DangerRating.get(ItemStack.EMPTY).isEmpty());
	}
}
