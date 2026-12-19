package org.unitego.containment;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Optional;

final class CannedEnkephalin extends Item {
	private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, "lobecorp");
	private static final DeferredHolder<SoundEvent, SoundEvent> OPEN = sound("enkephalin.open");
	private static final DeferredHolder<SoundEvent, SoundEvent> DRINK = sound("enkephalin.drink");
	private static final DeferredHolder<SoundEvent, SoundEvent> EMPTY = sound("enkephalin.drink_up");
	private static final int DURATION = 84;

	CannedEnkephalin(Properties properties) { super(properties); }

	private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
		return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("lobecorp", name)));
	}

	static void init(IEventBus bus) { SOUNDS.register(bus); }

	@Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
		var stack = player.getItemInHand(hand);
		if (!stack.is(this) || !Backstreets.start(player, hand, stack, Optional.empty())) return InteractionResult.FAIL;
		return InteractionResult.CONSUME;
	}

	@Override public int getUseDuration(ItemStack stack, LivingEntity user) { return DURATION; }
	@Override public ItemUseAnimation getUseAnimation(ItemStack stack) { return ItemUseAnimation.DRINK; }

	@Override public void onUseTick(Level level, LivingEntity user, ItemStack stack, int remaining) {
		if (!(user instanceof ServerPlayer player) || !Backstreets.tick(player, stack)) return;
		var sound = switch (DURATION - remaining) {
			case 13 -> OPEN.get();
			case 35, 40, 45 -> DRINK.get();
			case 51 -> EMPTY.get();
			case 66 -> SoundEvents.PLAYER_BURP;
			default -> null;
		};
		if (sound != null) level.playSound(null, user.getX(), user.getY(), user.getZ(), sound, SoundSource.PLAYERS, 1, 1);
	}

	@Override public void onStopUsing(ItemStack stack, LivingEntity user, int remaining) {
		if (user instanceof ServerPlayer player) Backstreets.stop(player, stack);
	}

	@Override public boolean onDroppedByPlayer(ItemStack stack, Player player) {
		if (player instanceof ServerPlayer actor && Backstreets.active(actor, stack)) actor.stopUsingItem();
		return true;
	}

	@Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity user) {
		if (user instanceof ServerPlayer player && player.getUseItemRemainingTicks() <= 0 && Backstreets.finish(player, stack)) {
			stack.consume(1, player);
		}
		return stack;
	}
}
