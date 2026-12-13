package org.unitego.containment;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.unitego.seedoflight.api.combat.EquipmentComponents;

import java.util.List;

final class Backstreets {
	static final ResourceKey<Level> MIDNIGHT = ResourceKey.create(Registries.DIMENSION,
			Identifier.parse("lobecorp:city/backstreets/midnight_cleanup"));
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("lobecorp");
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

	static void init(IEventBus bus) {
		ITEMS.register(bus);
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
