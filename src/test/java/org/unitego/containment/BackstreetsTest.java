package org.unitego.containment;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.attachment.AttachmentHolder;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.unitego.containment.WarpAnchor.Destination;
import org.unitego.containment.WarpAnchor.Location;
import org.unitego.containment.WarpAnchorRift.Phase;
import org.unitego.seedoflight.api.client.WorldEffects;
import org.unitego.seedoflight.api.combat.EquipmentComponents;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackstreetsTest {
	private static final Vec3 HOME = new Vec3(4.25, 64.5, -13.75);
	private static final Vec3 AWAY = new Vec3(35.75, 87, -7.25);
	private final ServerPlayer player = mock(ServerPlayer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final Inventory inventory = mock(Inventory.class);
	private final AttachmentHolder data = new AttachmentHolder() {};
	private ItemStack fuel = stack(Backstreets.CAN.get(), 5);
	private ItemStack held = stack(Backstreets.ANCHOR.get(), 1);
	private ItemStack using = ItemStack.EMPTY;
	private InteractionHand hand = MAIN_HAND;
	private Vec3 position = HOME;
	private MockedStatic<PacketDistributor> packets;

	private static ItemStack stack(Item item, int count) {
		return new ItemStack(Holder.direct(item, DataComponentMap.EMPTY), count);
	}

	private static void bindUse(ServerPlayer actor, AttachmentHolder attachments) {
		when(actor.getExistingDataOrNull(Backstreets.USING)).thenAnswer(call -> attachments.getExistingDataOrNull(Backstreets.USING));
		when(actor.setData(eq(Backstreets.USING), any())).thenAnswer(call -> attachments.setData(Backstreets.USING, call.getArgument(1)));
		when(actor.removeData(Backstreets.USING)).thenAnswer(call -> attachments.removeData(Backstreets.USING));
	}

	@AfterEach void releasePackets() {
		packets.close();
	}

	@BeforeEach void setup() {
		packets = mockStatic(PacketDistributor.class);
		WarpAnchor.EMPTY.write(held);
		when(level.getServer()).thenReturn(server);
		when(server.getLevel(Level.OVERWORLD)).thenReturn(level);
		when(level.dimension()).thenReturn(Level.OVERWORLD);
		when(level.getLevel()).thenReturn(level);
		when(player.level()).thenReturn(level);
		when(player.position()).thenAnswer(call -> position);
		when(player.getX()).thenAnswer(call -> position.x);
		when(player.getZ()).thenAnswer(call -> position.z);
		when(player.blockPosition()).thenReturn(BlockPos.ZERO);
		when(player.getInventory()).thenReturn(inventory);
		when(inventory.iterator()).thenAnswer(call -> List.of(held, fuel).iterator());
		when(player.getItemInHand(MAIN_HAND)).thenAnswer(call -> held);
		when(player.getItemInHand(OFF_HAND)).thenAnswer(call -> fuel);
		when(player.getUsedItemHand()).thenAnswer(call -> hand);
		when(player.getUseItem()).thenAnswer(call -> using);
		when(player.isUsingItem()).thenAnswer(call -> !using.isEmpty());
		bindUse(player, data);
		doAnswer(call -> {
			hand = call.getArgument(0);
			using = player.getItemInHand(hand);
			return null;
		}).when(player).startUsingItem(any());
		doAnswer(call -> {
			if (!using.isEmpty()) using.onStopUsing(player, player.getUseItemRemainingTicks());
			using = ItemStack.EMPTY;
			return null;
		}).when(player).stopUsingItem();
	}

	private WarpAnchor state() { return WarpAnchor.read(held).orElseThrow(); }

	private void start() {
		assertSame(InteractionResult.CONSUME, held.use(level, player, MAIN_HAND));
	}

	private void finish() {
		assertSame(held, held.finishUsingItem(level, player));
		player.stopUsingItem();
		assertNull(data.getExistingDataOrNull(Backstreets.USING));
		assertTrue(state().origin().isEmpty());
		assertFalse(state().clearing());
	}

	private void fixed() {
		held = stack(Backstreets.FIXED.get(), 1);
		WarpAnchor.fixed(Backstreets.MIDNIGHT).write(held);
	}

	@Test void riftReleaseUsesServerOpennessAndIgnoresOlderGenerations() {
		var id = UUID.randomUUID();
		var first = mock(WorldEffects.Playback.class);
		var second = mock(WorldEffects.Playback.class);
		var third = mock(WorldEffects.Playback.class);
		try (var effects = mockStatic(WorldEffects.class)) {
			effects.when(() -> WorldEffects.start(any(), any(), anyInt())).thenReturn(first, second, third);
			when(level.getGameTime()).thenReturn(45L);
			var open = new WarpAnchorRift(Level.OVERWORLD, id, HOME, Phase.OPEN, 10, 1);
			WarpAnchorRiftClient.receive(level, open);
			WarpAnchorRiftClient.receive(level, open);
			var cancel = new WarpAnchorRift(Level.OVERWORLD, id, HOME, Phase.CANCEL, 35, 1);
			WarpAnchorRiftClient.receive(level, cancel);
			WarpAnchorRiftClient.receive(level, cancel);
			verify(first).scale(doubleThat(scale -> Math.abs(scale - 0.85) < 1e-6));
			verify(first).release();
			WarpAnchorRiftClient.receive(level, new WarpAnchorRift(Level.OVERWORLD, id, HOME, Phase.OPEN, 40, 2));
			WarpAnchorRiftClient.receive(level, cancel);
			verifyNoInteractions(second);
			WarpAnchorRiftClient.receive(level, new WarpAnchorRift(Level.OVERWORLD, id, HOME, Phase.OPEN, 45, 3));
			verify(second).release();
			WarpAnchorRiftClient.receive(level, new WarpAnchorRift(Level.OVERWORLD, id, HOME, Phase.TRANSFER, 145, 3));
			verify(third).scale(1);
		} finally {
			WarpAnchorRiftClient.clear();
		}
		verify(third).release();
	}

	@Test void editableAnchorRecordsAndReturnsWithExactPoseEvenInCreative() {
		when(player.hasInfiniteMaterials()).thenReturn(true);
		when(player.getYRot()).thenReturn(33F);
		when(player.getXRot()).thenReturn(-11F);
		assertEquals(100, held.getUseDuration(player));
		start();
		finish();
		var home = Destination.capture(player);
		assertEquals(home, state().anchor().orElseThrow());
		assertEquals(4, fuel.getCount());
		position = AWAY;
		when(player.getYRot()).thenReturn(-22F);
		when(player.getXRot()).thenReturn(7F);
		var away = Destination.capture(player);
		when(player.teleport(any(TeleportTransition.class))).thenReturn(player);
		start();
		finish();
		assertEquals(away, state().returnPoint().orElseThrow());
		assertEquals(3, fuel.getCount());
		position = HOME;
		start();
		finish();
		var trips = ArgumentCaptor.forClass(TeleportTransition.class);
		verify(player, times(2)).teleport(trips.capture());
		assertEquals(List.of(new Location(HOME, 33, -11), new Location(AWAY, -22, 7)), trips.getAllValues().stream()
				.map(trip -> new Location(trip.position(), trip.yRot(), trip.xRot())).toList());
		verify(level, never()).noCollision(any(), any(), anyBoolean());
		assertEquals(home, state().anchor().orElseThrow());
		assertTrue(state().returnPoint().isEmpty());
		assertEquals(2, fuel.getCount());
	}

	@Test void loadedAnchorDropsOnlyInterruptedChargeAndClearsOneRecordPerUse() throws Exception {
		var saved = TagParser.parseCompoundFully("""
				{anchor:{dimension:"minecraft:overworld",location:{position:[1.25d,65d,9d],yaw:6f,pitch:7f}},
				return_point:{dimension:"minecraft:the_nether",location:{position:[3d,32d,2d],yaw:-8f,pitch:4f}},
				clearing:true,charge_origin:{dimension:"minecraft:overworld"}}
				""");
		held.set(EquipmentComponents.WARP.get(), CustomData.of(saved));
		held.inventoryTick(level, player, EquipmentSlot.MAINHAND);
		assertTrue(state().origin().isEmpty());
		assertFalse(state().clearing());
		assertEquals(Level.NETHER, state().returnPoint().orElseThrow().dimension());
		when(player.isShiftKeyDown()).thenReturn(true);
		start();
		when(player.isShiftKeyDown()).thenReturn(false);
		held.inventoryTick(level, player, EquipmentSlot.MAINHAND);
		assertTrue(state().clearing());
		finish();
		assertTrue(state().returnPoint().isEmpty());
		assertEquals(new Location(new Vec3(1.25, 65, 9), 6, 7), state().anchor().orElseThrow().location().orElseThrow());
		when(player.isShiftKeyDown()).thenReturn(true);
		start();
		finish();
		assertEquals(WarpAnchor.EMPTY, state());
		start();
		finish();
		assertEquals(3, fuel.getCount());
		verify(player, never()).teleport(any(TeleportTransition.class));
	}

	@Test void lockedPresetPermitsClearingOnlyTheReturn() {
		fixed();
		var preset = state();
		preset.returning(Optional.of(Destination.capture(player))).write(held);
		when(player.isShiftKeyDown()).thenReturn(true);
		start();
		finish();
		assertEquals(preset, state());
		assertEquals(4, fuel.getCount());
		start();
		finish();
		assertEquals(preset, state());
		assertEquals(4, fuel.getCount());
	}

	@Test void canceledOrReplayedTransferCannotSpendAgainOrLoseTheReturn() {
		fixed();
		var preset = state();
		var returning = preset.returning(Optional.of(Destination.capture(player)));
		returning.write(held);
		position = AWAY;
		start();
		finish();
		assertEquals(returning, state());
		assertEquals(5, fuel.getCount());
		when(player.teleport(any(TeleportTransition.class))).thenAnswer(call -> {
			held.finishUsingItem(level, player);
			player.stopUsingItem();
			return player;
		});
		start();
		finish();
		held.finishUsingItem(level, player);
		verify(player, times(2)).teleport(any(TeleportTransition.class));
		assertEquals(preset, state());
		assertEquals(4, fuel.getCount());
	}

	@Test void missingDimensionLostFuelAndLastTickMovementLeaveThePresetIntact() {
		fixed();
		var preset = state();
		start();
		finish();
		assertEquals(5, fuel.getCount());
		start();
		var reserve = fuel;
		fuel = ItemStack.EMPTY;
		finish();
		assertSame(InteractionResult.FAIL, held.use(level, player, MAIN_HAND));
		fuel = reserve;
		start();
		position = HOME.add(0.002, 0, 0);
		finish();
		position = HOME;
		start();
		when(level.dimension()).thenReturn(Level.NETHER);
		held.onUseTick(level, player, 1);
		assertFalse(player.isUsingItem());
		verify(server).getLevel(Backstreets.MIDNIGHT);
		assertEquals(preset, state());
		assertEquals(5, fuel.getCount());
	}

	@Test void replacementCannotInheritChargeAndDropClearsBeforeSplitting() {
		fixed();
		var original = held;
		var preset = state();
		start();
		assertTrue(state().origin().isPresent());
		assertSame(InteractionResult.FAIL, fuel.use(level, player, OFF_HAND));
		fixed();
		using = held;
		held.onUseTick(level, player, 50);
		assertFalse(player.isUsingItem());
		assertEquals(preset, WarpAnchor.read(original).orElseThrow());
		assertEquals(preset, state());
		start();
		assertTrue(held.onDroppedByPlayer(player));
		assertFalse(player.isUsingItem());
		assertEquals(preset, state());
		assertEquals(5, fuel.getCount());
	}

	@Test void replacingTheComponentOnTheSameStackInvalidatesOnlyThePendingAction() {
		fixed();
		var revision = state().returning(Optional.of(Destination.capture(player)));
		start();
		revision.write(held);
		finish();
		assertEquals(revision, state());
		assertEquals(5, fuel.getCount());
		verify(player, never()).teleport(any(TeleportTransition.class));
	}

	@Test void outOfWorldReturnIsNeitherUsedNorSilentlyReplacedByThePreset() {
		fixed();
		var invalid = new Location(new Vec3(30_000_000, 64, 0), 0, 0);
		var saved = state().returning(Optional.of(new Destination(Level.OVERWORLD, Optional.of(invalid))));
		saved.write(held);
		start();
		finish();
		assertEquals(saved, state());
		assertEquals(5, fuel.getCount());
		verify(player, never()).teleport(any(TeleportTransition.class));
		verify(server, never()).getLevel(Backstreets.MIDNIGHT);
	}

	@Test void surfaceChecksPassengerSpaceBeforeDismountAndKeepsFrozenOffsets() {
		fixed();
		var city = mock(ServerLevel.class);
		var border = mock(WorldBorder.class);
		when(server.getLevel(Backstreets.MIDNIGHT)).thenReturn(city);
		when(city.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		when(border.isWithinBounds(any(AABB.class))).thenReturn(true);
		var surface = new BlockPos(4, -56, -14);
		when(city.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(4, 0, -14))).thenReturn(surface);
		when(city.getBlockState(surface.below())).thenReturn(Blocks.STONE.defaultBlockState());
		var companion = mock(Entity.class);
		var offset = new Vec3(4, 2, -1);
		when(companion.position()).thenReturn(HOME.add(offset));
		when(companion.getYRot()).thenReturn(75F);
		when(companion.getXRot()).thenReturn(-9F);
		when(player.getBoundingBox()).thenReturn(AABB.ofSize(HOME, 0.6, 1.8, 0.6));
		when(companion.getBoundingBox()).thenReturn(AABB.ofSize(HOME.add(offset), 1, 1, 1));
		when(level.getEntities(same(player), any(AABB.class), any())).thenReturn(List.of(companion));
		when(city.noCollision(same(player), any(AABB.class), eq(true))).thenReturn(true);
		start();
		finish();
		verify(companion, never()).stopRiding();
		verify(player, never()).teleport(any(TeleportTransition.class));
		assertTrue(state().returnPoint().isEmpty());
		assertEquals(5, fuel.getCount());
		when(city.noCollision(same(companion), any(AABB.class), eq(true))).thenReturn(true);
		when(player.teleport(any(TeleportTransition.class))).thenAnswer(call -> {
			position = call.getArgument(0, TeleportTransition.class).position();
			return player;
		});
		start();
		when(player.getYRot()).thenReturn(90F);
		held.onUseTick(level, player, 1);
		finish();
		assertEquals(new Vec3(HOME.x, -56, HOME.z), position);
		assertEquals(new Location(HOME, 90, 0), state().returnPoint().orElseThrow().location().orElseThrow());
		var trip = ArgumentCaptor.forClass(TeleportTransition.class);
		verify(companion).teleport(trip.capture());
		assertSame(city, trip.getValue().newLevel());
		assertEquals(position.add(offset), trip.getValue().position());
		assertEquals(75F, trip.getValue().yRot());
		assertEquals(-9F, trip.getValue().xRot());
		assertEquals(4, fuel.getCount());
	}

	@Test void offhandDrinkFinishesOnceAndRespectsInfiniteMaterials() {
		assertEquals(84, fuel.getUseDuration(player));
		assertEquals(ItemUseAnimation.DRINK, fuel.getUseAnimation());
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		assertSame(InteractionResult.FAIL, held.use(level, player, MAIN_HAND));
		for (int remaining = 84; remaining > 1; remaining--) fuel.onUseTick(level, player, remaining);
		when(player.getUseItemRemainingTicks()).thenReturn(1);
		fuel.finishUsingItem(level, player);
		assertEquals(5, fuel.getCount());
		fuel.onUseTick(level, player, 1);
		when(player.getUseItemRemainingTicks()).thenReturn(0);
		assertSame(fuel, fuel.finishUsingItem(level, player));
		fuel.finishUsingItem(level, player);
		assertEquals(4, fuel.getCount());
		player.stopUsingItem();
		when(player.hasInfiniteMaterials()).thenReturn(true);
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		fuel.finishUsingItem(level, player);
		assertEquals(4, fuel.getCount());
		verify(player, never()).heal(anyFloat());
		verify(player, never()).getFoodData();
	}

	@Test void interruptedReplacedOrCanceledDrinkConsumesNeitherStack() {
		var original = fuel;
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		fuel.releaseUsing(level, player, 1);
		player.stopUsingItem();
		fuel.finishUsingItem(level, player);
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		fuel = original.copy();
		using = fuel;
		fuel.onUseTick(level, player, 1);
		assertFalse(player.isUsingItem());
		fuel.finishUsingItem(level, player);
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		when(player.getUseItemRemainingTicks()).thenReturn(-2);
		fuel.finishUsingItem(level, player);
		assertNull(data.getExistingDataOrNull(Backstreets.USING));
		assertEquals(5, original.getCount());
		assertEquals(5, fuel.getCount());
	}

	@Test void droppedCanAndRejectedStartsLeaveNoActiveUse() {
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		assertTrue(fuel.onDroppedByPlayer(player));
		assertFalse(player.isUsingItem());
		assertNull(data.getExistingDataOrNull(Backstreets.USING));
		doNothing().when(player).startUsingItem(any());
		assertSame(InteractionResult.FAIL, held.use(level, player, MAIN_HAND));
		assertSame(InteractionResult.FAIL, fuel.use(level, player, OFF_HAND));
		assertNull(data.getExistingDataOrNull(Backstreets.USING));
		assertEquals(5, fuel.getCount());
	}

	@Test void cancelingOnePlayerCannotCancelAnotherOrReplayIntoTheNextHand() {
		var other = mock(ServerPlayer.class);
		var otherData = new AttachmentHolder() {};
		bindUse(other, otherData);
		var otherCan = fuel.copy();
		when(other.getItemInHand(OFF_HAND)).thenReturn(otherCan);
		when(other.getUsedItemHand()).thenReturn(OFF_HAND);
		when(other.isUsingItem()).thenReturn(false, true);
		when(other.getUseItem()).thenReturn(otherCan);
		fixed();
		start();
		assertSame(InteractionResult.CONSUME, otherCan.use(level, other, OFF_HAND));
		player.stopUsingItem();
		assertTrue(state().origin().isEmpty());
		assertSame(InteractionResult.CONSUME, fuel.use(level, player, OFF_HAND));
		held.onUseTick(level, player, 1);
		held.finishUsingItem(level, player);
		assertTrue(Backstreets.active(player, fuel));
		otherCan.finishUsingItem(level, other);
		assertNull(otherData.getExistingDataOrNull(Backstreets.USING));
		assertEquals(4, otherCan.getCount());
		assertEquals(5, fuel.getCount());
		fuel.finishUsingItem(level, player);
		assertEquals(4, fuel.getCount());
	}

	@Test void midnightProtectsBlocksAndRejectsNaturalSpawnsOnlyInItsOwnDimension() {
		held = stack(Items.WATER_BUCKET, 1);
		var bus = NeoForge.EVENT_BUS;
		var stone = Blocks.STONE.defaultBlockState();
		assertFalse(bus.post(new BreakBlockEvent(level, BlockPos.ZERO, stone, player)).isCanceled());
		assertFalse(bus.post(new PlayerInteractEvent.RightClickItem(player, MAIN_HAND)).isCanceled());
		when(level.dimension()).thenReturn(Backstreets.MIDNIGHT);
		when(player.isCreative()).thenReturn(true);
		assertTrue(bus.post(new BreakBlockEvent(level, BlockPos.ZERO, stone, player)).isCanceled());
		var bucket = bus.post(new PlayerInteractEvent.RightClickItem(player, MAIN_HAND));
		assertTrue(bucket.isCanceled());
		assertSame(InteractionResult.FAIL, bucket.getCancellationResult());
		assertFalse(bus.post(new PlayerInteractEvent.RightClickItem(player, OFF_HAND)).isCanceled());
		var blocks = new ArrayList<>(List.of(BlockPos.ZERO));
		var blast = bus.post(new ExplosionEvent.Detonate(level, mock(ServerExplosion.class), List.of(player), blocks));
		assertTrue(blast.getAffectedBlocks().isEmpty());
		assertEquals(List.of(player), blast.getAffectedEntities());
		var placement = bus.post(new MobSpawnEvent.SpawnPlacementCheck(EntityType.COW, level,
				EntitySpawnReason.NATURAL, BlockPos.ZERO, RandomSource.create(7), true));
		assertEquals(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL, placement.getResult());
		var check = bus.post(new MobSpawnEvent.PositionCheck(mock(Mob.class), level, EntitySpawnReason.NATURAL, null));
		assertEquals(MobSpawnEvent.PositionCheck.Result.FAIL, check.getResult());
	}
}
