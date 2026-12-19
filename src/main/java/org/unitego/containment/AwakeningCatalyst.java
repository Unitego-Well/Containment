package org.unitego.containment;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkProgram;

final class AwakeningCatalyst extends Item {
	private final int rating;

	AwakeningCatalyst(Properties properties, int rating) {
		super(properties);
		this.rating = rating;
	}

	@Override public InteractionResult useOn(UseOnContext context) {
		if (!(context.getLevel().getBlockEntity(context.getClickedPos()) instanceof StationNode node)
				|| node.kind() != StationBlock.Kind.CORE) return InteractionResult.PASS;
		if (!(context.getPlayer() instanceof ServerPlayer actor)) return InteractionResult.SUCCESS;
		var stack = findEgg(actor);
		var egg = stack.get(FacilityBlocks.TOKEN.get());
		if (egg == null) return InteractionResult.FAIL;
		var service = FacilityService.find(actor.level().getServer()).orElseThrow();
		var risk = service.program(egg.species()).map(WorkProgram::risk)
				.or(() -> service.tool(egg.species()).map(ToolProgram::risk));
		if (risk.isEmpty() || risk.get().rating() != rating || !SpecimenIntake.place(actor, node, stack)) return InteractionResult.FAIL;
		if (!actor.isCreative()) context.getItemInHand().shrink(1);
		return InteractionResult.SUCCESS;
	}

	private static ItemStack findEgg(ServerPlayer actor) {
		var offhand = actor.getOffhandItem();
		if (offhand.is(FacilityBlocks.EGG.get()) && offhand.has(FacilityBlocks.TOKEN.get())) return offhand;
		for (var item : actor.getInventory()) {
			if (item.is(FacilityBlocks.EGG.get()) && item.has(FacilityBlocks.TOKEN.get())) return item;
		}
		return ItemStack.EMPTY;
	}
}
