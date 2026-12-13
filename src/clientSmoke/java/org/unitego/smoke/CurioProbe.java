package org.unitego.smoke;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.seedoflight.api.combat.EquipmentDamageEvent;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.List;

final class CurioProbe {
	private static final Identifier CHARM = Identifier.parse("lobecorp:magic_bullet_curios");
	private static final Identifier BACK = Identifier.parse("lobecorp:comprehension_back_curios");

	private CurioProbe() {}

	static void equip(ServerPlayer player) {
		var slots = CuriosApi.getCuriosInventory(player).orElseThrow();
		if (slots.getStacksHandler("ego_curios_mouth").isEmpty()) slots.loadDatapacks();
		var mouth = slots.getStacksHandler("ego_curios_mouth").orElseThrow().getStacks();
		var back = slots.getStacksHandler("ego_curios_left_back").orElseThrow().getStacks();
		if (!mouth.getStackInSlot(0).isEmpty() || !back.getStackInSlot(0).isEmpty()) throw new IllegalStateException("Expected fresh slots");
		var held = player.getMainHandItem();
		if (EquipmentDamageEvent.apply(player, held, 21) != 21) throw new IllegalStateException("Unexpected unequipped bonus");
		mouth.setStackInSlot(0, new ItemStack(BuiltInRegistries.ITEM.getOptional(CHARM).orElseThrow()));
		if (EquipmentDamageEvent.apply(player, held, 21) != 24) throw new IllegalStateException("Expected exactly one charm bonus");
		mouth.setStackInSlot(0, ItemStack.EMPTY);
		if (EquipmentDamageEvent.apply(player, held, 21) != 21) throw new IllegalStateException("Charm bonus survived removal");
		back.setStackInSlot(0, new ItemStack(BuiltInRegistries.ITEM.getOptional(BACK).orElseThrow()));
	}

	static boolean equipped(Player player) {
		return CuriosApi.getCuriosInventory(player).orElseThrow().isEquipped(BuiltInRegistries.ITEM.getOptional(BACK).orElseThrow());
	}

	static boolean animating(Player player) {
		var type = NeoForgeRegistries.ATTACHMENT_TYPES.getOptional(Identifier.parse("ego_curios:back_motions")).orElseThrow();
		return player.getExistingDataOrNull(type) instanceof List<?> motions && motions.size() == 1;
	}
}
