package org.unitego.containment;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.seedoflight.api.combat.EquipmentComponents;

import java.util.List;
import java.util.Optional;

final class Backstreets {
	static final ResourceKey<Level> MIDNIGHT = ResourceKey.create(Registries.DIMENSION,
			Identifier.parse("lobecorp:city/backstreets/midnight_cleanup"));
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("lobecorp");
	private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
			DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Containment.ID);
	static final DeferredHolder<AttachmentType<?>, AttachmentType<Use>> USING = ATTACHMENTS.register("backstreets_use",
			() -> AttachmentType.builder(() -> new Use(ItemStack.EMPTY, InteractionHand.MAIN_HAND, CustomData.EMPTY)).build());
	static final DeferredItem<CannedEnkephalin> CAN = ITEMS.registerItem("canned_enkephalin", CannedEnkephalin::new);
	static final DeferredItem<WarpAnchorItem> ANCHOR = anchor("warp_anchor", WarpAnchor.EMPTY);
	static final DeferredItem<WarpAnchorItem> FIXED = anchor("warp_anchor_backstreets_midnight", WarpAnchor.fixed(MIDNIGHT));

	private static DeferredItem<WarpAnchorItem> anchor(String name, WarpAnchor anchor) {
		return ITEMS.registerItem(name, WarpAnchorItem::new, properties -> properties.stacksTo(1)
				.component(EquipmentComponents.WARP.get(), anchor.encode())
				.component(DataComponents.LORE, new ItemLore(List.of(Component.translatable("item.lobecorp.warp_anchor.description")))));
	}

	private static boolean protectedWorld(LevelAccessor level) {
		return level instanceof Level world && world.dimension().equals(MIDNIGHT);
	}

	// NeoForge 允许同种物品换栈续用。服务端只接受起手的栈，客户端仍可接收同步副本。
	record Use(ItemStack stack, InteractionHand hand, CustomData warp) {}

	static boolean start(Player player, InteractionHand hand, ItemStack stack, Optional<WarpAnchor> anchor) {
		if (player.isUsingItem()) return false;
		var component = EquipmentComponents.WARP.get();
		var before = stack.get(component);
		player.startUsingItem(hand);
		if (!player.isUsingItem() || player.getUseItem() != stack || player.getUsedItemHand() != hand) return false;
		if (player.getItemInHand(hand) != stack || stack.get(component) != before) {
			player.stopUsingItem();
			return false;
		}
		if (player instanceof ServerPlayer actor) {
			anchor.ifPresent(data -> {
				var charged = data.charge(actor, actor.isShiftKeyDown());
				charged.write(stack);
				WarpAnchorRift.open(actor, charged);
			});
			actor.setData(USING, new Use(stack, hand, stack.getOrDefault(component, CustomData.EMPTY)));
		}
		return true;
	}

	static boolean active(ServerPlayer player, ItemStack stack) {
		var use = player.getExistingDataOrNull(USING);
		return use != null && use.stack() == stack && player.isUsingItem() && player.getUsedItemHand() == use.hand()
				&& player.getUseItem() == stack && player.getItemInHand(use.hand()) == stack
				&& stack.getOrDefault(EquipmentComponents.WARP.get(), CustomData.EMPTY) == use.warp();
	}

	static boolean tick(ServerPlayer player, ItemStack stack) {
		if (active(player, stack)) return true;
		if (player.getUseItem() == stack) player.stopUsingItem();
		return false;
	}

	static boolean finish(ServerPlayer player, ItemStack stack) {
		if (!active(player, stack) || player.getUseItemRemainingTicks() < 0) {
			stop(player, stack);
			return false;
		}
		player.removeData(USING);
		return true;
	}

	static void stop(ServerPlayer player, ItemStack stack) {
		var use = player.getExistingDataOrNull(USING);
		if (use == null || (use.stack() != stack && player.getUseItem() != stack)) return;
		player.removeData(USING);
		if (use.stack().getItem() instanceof WarpAnchorItem) {
			var data = WarpAnchor.read(use.stack()).orElse(null);
			if (data != null) WarpAnchorRift.close(player, data, WarpAnchorRift.Phase.CANCEL);
			WarpAnchor.resetCharge(use.stack());
		}
	}

	static void cancel(ServerPlayer player, ItemStack stack) {
		var data = WarpAnchor.read(stack).orElse(null);
		if (data != null) WarpAnchorRift.close(player, data, WarpAnchorRift.Phase.CANCEL);
		WarpAnchor.resetCharge(stack);
	}

	static void init(IEventBus bus) {
		ITEMS.register(bus);
		ATTACHMENTS.register(bus);
		CannedEnkephalin.init(bus);
		bus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.FOOD_AND_DRINKS) event.accept(CAN.get());
			if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
				event.accept(ANCHOR.get());
				event.accept(FIXED.get());
			}
		});
		var events = NeoForge.EVENT_BUS;
		events.addListener((BreakBlockEvent event) -> {
			if (protectedWorld(event.getLevel())) event.setCanceled(true);
		});
		events.addListener((BlockEvent.EntityPlaceEvent event) -> {
			if (protectedWorld(event.getLevel())) event.setCanceled(true);
		});
		events.addListener((BlockEvent.BlockToolModificationEvent event) -> {
			if (protectedWorld(event.getLevel())) event.setCanceled(true);
		});
		events.addListener((BlockEvent.FluidPlaceBlockEvent event) -> {
			if (protectedWorld(event.getLevel())) event.setCanceled(true);
		});
		events.addListener((ExplosionEvent.Detonate event) -> {
			if (protectedWorld(event.getLevel())) event.getAffectedBlocks().clear();
		});
		events.addListener((EntityMobGriefingEvent event) -> {
			if (protectedWorld(event.getEntity().level())) event.setCanGrief(false);
		});
		events.addListener((MobSpawnEvent.SpawnPlacementCheck event) -> {
			if (protectedWorld(event.getLevel().getLevel())) event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
		});
		events.addListener((MobSpawnEvent.PositionCheck event) -> {
			if (protectedWorld(event.getLevel().getLevel())) event.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);
		});
		events.addListener((PlayerInteractEvent.RightClickItem event) -> {
			if (protectedWorld(event.getLevel()) && event.getItemStack().getItem() instanceof BucketItem) {
				event.setCancellationResult(InteractionResult.FAIL);
				event.setCanceled(true);
			}
		});
		events.addListener((PlayerInteractEvent.RightClickBlock event) -> {
			if (protectedWorld(event.getLevel()) && event.getItemStack().getItem() instanceof BucketItem) {
				event.setCancellationResult(InteractionResult.FAIL);
				event.setCanceled(true);
			}
		});
	}
}
