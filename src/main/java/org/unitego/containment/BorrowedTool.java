package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

final class BorrowedTool extends Item {
	record Receipt(UUID facility, UUID specimen, long version) {
		static final Codec<Receipt> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("facility").forGetter(Receipt::facility),
				UUIDUtil.CODEC.fieldOf("specimen").forGetter(Receipt::specimen),
				Codec.LONG.fieldOf("version").forGetter(Receipt::version)
		).apply(fields, Receipt::new));
	}
	BorrowedTool(Properties properties) { super(properties.stacksTo(1)); }

	@Override public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, EquipmentSlot slot) {
		if (owner instanceof ServerPlayer player && !ToolPrograms.current(level.getServer()).validReceipt(player, stack)) {
			stack.setCount(0);
		}
	}
}
