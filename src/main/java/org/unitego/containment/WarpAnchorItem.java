package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.unitego.containment.WarpAnchor.Destination;
import org.unitego.containment.WarpAnchor.Location;

import java.util.Optional;

final class WarpAnchorItem extends Item {
	private static final int DURATION = 100;
	private static final double RADIUS = 5.5;

	WarpAnchorItem(Properties properties) { super(properties); }

	private static ItemStack fuel(Player player) {
		for (var stack : player.getInventory()) if (stack.is(Backstreets.CAN.get())) return stack;
		return ItemStack.EMPTY;
	}

	private static void message(ServerPlayer player, String key) {
		player.sendSystemMessage(Component.translatable("item.lobecorp.warp_anchor." + key), true);
	}

	@Override public int getUseDuration(ItemStack stack, LivingEntity user) { return DURATION; }

	@Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
		var stack = player.getItemInHand(hand);
		if (!stack.is(this)) return InteractionResult.FAIL;
		if (fuel(player).isEmpty()) {
			if (player instanceof ServerPlayer actor) message(actor, "fuel_required");
			return InteractionResult.FAIL;
		}
		var data = WarpAnchor.read(stack);
		if (data.isEmpty() || !Backstreets.start(player, hand, stack, data)) return InteractionResult.FAIL;
		return InteractionResult.CONSUME;
	}

	@Override public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, EquipmentSlot slot) {
		if (owner instanceof ServerPlayer player) {
			if (!Backstreets.active(player, stack)) Backstreets.cancel(player, stack);
		} else {
			WarpAnchor.resetCharge(stack);
		}
	}

	@Override public boolean onDroppedByPlayer(ItemStack stack, Player player) {
		if (player instanceof ServerPlayer actor && Backstreets.active(actor, stack)) actor.stopUsingItem();
		return true;
	}

	@Override public void onUseTick(Level level, LivingEntity user, ItemStack stack, int remaining) {
		if (!(user instanceof ServerPlayer player) || !Backstreets.tick(player, stack)) return;
		var data = WarpAnchor.read(stack).orElse(null);
		if (data == null || data.moved(user)) user.stopUsingItem();
	}

	@Override public void onStopUsing(ItemStack stack, LivingEntity user, int remaining) {
		if (user instanceof ServerPlayer player) Backstreets.stop(player, stack);
	}

	@Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity user) {
		if (!(user instanceof ServerPlayer player) || !Backstreets.finish(player, stack)) return stack;
		var charge = WarpAnchor.read(stack).orElse(null);
		if (charge == null) return stack;
		if (charge.moved(player)) {
			WarpAnchorRift.close(player, charge, WarpAnchorRift.Phase.CANCEL);
			WarpAnchor.resetCharge(stack);
			return stack;
		}
		var fuel = fuel(player);
		boolean completed = false;
		if (fuel.isEmpty()) message(player, "fuel_required");
		else if (activate(stack, charge, player)) {
			fuel.shrink(1);
			completed = true;
		}
		WarpAnchor.resetCharge(stack);
		WarpAnchorRift.close(player, charge, completed ? WarpAnchorRift.Phase.TRANSFER : WarpAnchorRift.Phase.CANCEL);
		return stack;
	}

	private static boolean activate(ItemStack stack, WarpAnchor data, ServerPlayer player) {
		if (data.clearing()) {
			if (data.returnPoint().isPresent()) {
				data.returning(Optional.empty()).write(stack);
				message(player, "return_cleared");
			} else if (data.editable() && data.anchor().isPresent()) {
				WarpAnchor.EMPTY.write(stack);
				message(player, "cleared");
			} else {
				message(player, data.anchor().isEmpty() ? "no_destination" : "anchor_locked");
				return false;
			}
			return true;
		}
		var departure = Destination.capture(player);
		var target = data.returnPoint().or(data::anchor);
		if (target.isEmpty()) {
			if (!data.editable()) {
				message(player, "anchor_locked");
				return false;
			}
			new WarpAnchor(Optional.of(departure), Optional.empty(), true, false, Optional.empty()).write(stack);
			message(player, "recorded");
			return true;
		}
		if (!transfer(player, target.get())) {
			message(player, "unavailable");
			return false;
		}
		data.returning(data.returnPoint().isPresent() ? Optional.empty() : Optional.of(departure)).write(stack);
		return true;
	}

	private static Optional<Location> landing(ServerLevel level, ServerPlayer player, Destination target) {
		if (target.location().isPresent()) {
			return target.location().filter(point -> point.position().isFinite() && Float.isFinite(point.yaw())
					&& Float.isFinite(point.pitch()) && Level.isInSpawnableBounds(BlockPos.containing(point.position())));
		}
		var column = BlockPos.containing(player.getX(), 0, player.getZ());
		if (!level.getWorldBorder().isWithinBounds(column)) return Optional.empty();
		level.getChunkAt(column);
		var surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
		var ground = surface.below();
		var state = level.getBlockState(ground);
		if (!state.getFluidState().isEmpty() || !state.isFaceSturdy(level, ground, Direction.UP)) return Optional.empty();
		return Optional.of(new Location(new Vec3(player.getX(), surface.getY(), player.getZ()), player.getYRot(), player.getXRot()));
	}

	private record Passenger(Entity entity, Vec3 point, float yaw, float pitch) {
		boolean fits(ServerLevel level) {
			var box = entity.getBoundingBox().move(point.subtract(entity.position()));
			return !level.isOutsideBuildHeight(BlockPos.containing(point))
					&& !level.isOutsideBuildHeight(BlockPos.containing(point.x, Math.nextDown(box.maxY), point.z))
					&& level.getWorldBorder().isWithinBounds(box) && level.noCollision(entity, box, true);
		}
	}

	private static boolean transfer(ServerPlayer player, Destination destination) {
		var level = player.level().getServer().getLevel(destination.dimension());
		if (level == null) return false;
		var landing = landing(level, player, destination).orElse(null);
		if (landing == null) return false;
		var center = player.position();
		var bounds = new AABB(center.x - RADIUS, center.y, center.z - RADIUS, center.x + RADIUS, center.y + 2 * RADIUS, center.z + RADIUS);
		var group = player.level().getEntities(player, bounds, entity -> !entity.isRemoved() && bounds.contains(entity.position()))
				.stream().map(entity -> new Passenger(entity, landing.position().add(entity.position().subtract(center)),
						entity.getYRot(), entity.getXRot())).toList();
		if (destination.location().isEmpty() && (!new Passenger(player, landing.position(), landing.yaw(), landing.pitch()).fits(level)
				|| group.stream().anyMatch(member -> !member.fits(level)))) return false;
		for (var member : group) {
			member.entity.stopRiding();
			member.entity.ejectPassengers();
		}
		player.stopRiding();
		player.ejectPassengers();
		var transition = new TeleportTransition(level, landing.position(), Vec3.ZERO, landing.yaw(), landing.pitch(), TeleportTransition.PLACE_PORTAL_TICKET);
		if (player.teleport(transition) == null) return false;
		for (var member : group) member.entity.teleport(transition.withPosition(member.point).withRotation(member.yaw, member.pitch));
		return true;
	}
}
