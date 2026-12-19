package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.unitego.seedoflight.api.control.EntityLeapUtil;
import org.unitego.seedoflight.api.control.EntityLeapUtil.Trajectory;

import java.util.List;

import static net.minecraft.SharedConstants.TICKS_PER_SECOND;

final class LeapPath {
	private static final double MAX_LEAP_DISTANCE = 12.0;
	private static final double MAX_LEAP_DISTANCE_SQUARED = MAX_LEAP_DISTANCE * MAX_LEAP_DISTANCE;
	private static final double RANGE_TOLERANCE_SQUARED = 1.0E-6;
	private static final double MAX_HORIZONTAL_SPEED = 1.8;
	private static final double MAX_VERTICAL_SPEED = 1.4;
	private static final double MIN_ARC_HEIGHT = 1.0;
	private static final double MAX_ARC_HEIGHT = 2.5;
	private static final double LANDING_SEARCH_HEIGHT = 1.0;
	private static final double LANDING_PENETRATION = 0.01;
	private static final double COLLISION_EPSILON = 1.0E-6;
	private static final float MOVEMENT_BLOCK_BELOW_OFFSET = 0.500001F;
	private static final int MAX_LEAP_TICKS = 2 * TICKS_PER_SECOND;

	private LeapPath() {}

	static Trajectory solve(Sweeper entity, Vec3 target) {
		if (!entity.onGround() || entity.isInWater() || entity.isInLava() || entity.onClimbable()
				|| entity.hasEffect(MobEffects.LEVITATION) || entity.hasEffect(MobEffects.SLOW_FALLING)
				|| target.subtract(entity.position()).horizontalDistanceSqr() > MAX_LEAP_DISTANCE_SQUARED + RANGE_TOLERANCE_SQUARED) {
			return null;
		}

		var path = new AABB(entity.position(), target).inflate(1);
		if (!entity.level().hasChunksAt(BlockPos.containing(path.minX, path.minY, path.minZ),
				BlockPos.containing(path.maxX, path.maxY, path.maxZ))) return null;
		Vec3 landing = findLandingPosition(entity, target);
		if (landing == null) {
			return null;
		}

		Vec3 displacement = landing.subtract(entity.position());
		double desiredArc = Mth.lerp(Mth.clamp(displacement.horizontalDistance() / MAX_LEAP_DISTANCE, 0.0, 1.0),
				MIN_ARC_HEIGHT, MAX_ARC_HEIGHT);
		// 探入只用于触发碰撞，弧高仍以真实支撑面为基准。
		double heightCorrection = Math.max(0.0, displacement.y) - Math.max(0.0, displacement.y - LANDING_PENETRATION);
		Trajectory trajectory = EntityLeapUtil.solve(displacement.subtract(0.0, LANDING_PENETRATION, 0.0),
				MIN_ARC_HEIGHT + heightCorrection, MAX_ARC_HEIGHT + heightCorrection, desiredArc + heightCorrection,
				entity.getGravity(), MAX_HORIZONTAL_SPEED, MAX_VERTICAL_SPEED, MAX_LEAP_TICKS);
		return trajectory != null && hasClearTrajectory(entity, landing, trajectory)
				? trajectory : null;
	}

	@SuppressWarnings("resource")
	private static Vec3 findLandingPosition(Sweeper entity, Vec3 target) {
		AABB targetBounds = entity.getBoundingBox().move(target.subtract(entity.position()));
		AABB searchBounds = new AABB(targetBounds.minX, target.y - LANDING_SEARCH_HEIGHT, targetBounds.minZ,
				targetBounds.maxX, target.y + LANDING_SEARCH_HEIGHT, targetBounds.maxZ);
		Vec3 nearest = null;
		double nearestDistance = Double.POSITIVE_INFINITY;
		for (var shape : entity.level().getBlockCollisions(entity, searchBounds)) {
			for (AABB surface : shape.toAabbs()) {
				double height = surface.maxY;
				double distance = Math.abs(height - target.y);
				if (distance > LANDING_SEARCH_HEIGHT || distance >= nearestDistance) {
					continue;
				}

				AABB bounds = targetBounds.move(0.0, height - target.y, 0.0);
				if (!isSupportedLanding(entity, bounds)) {
					continue;
				}

				nearest = new Vec3(target.x, height, target.z);
				nearestDistance = distance;
			}
		}

		return nearest;
	}

	@SuppressWarnings("resource")
	private static boolean isSupportedLanding(Sweeper entity, AABB bounds) {
		if (!entity.level().noBlockCollision(entity, bounds.deflate(COLLISION_EPSILON))
				|| !entity.level().noBorderCollision(entity, bounds)
				|| entity.level().containsAnyLiquid(bounds)) {
			return false;
		}

		Vec3 probe = new Vec3(0.0, -LANDING_PENETRATION, 0.0);
		return Entity.collideBoundingBox(entity, probe, bounds, entity.level(), List.of()).y
				> probe.y + COLLISION_EPSILON;
	}

	private static boolean hasClearTrajectory(Sweeper entity, Vec3 landing, Trajectory trajectory) {
		AABB bounds = entity.getBoundingBox();
		Vec3 movement = trajectory.movement();
		for (int tick = 1; tick <= trajectory.flightTicks(); tick++) {
			Vec3 allowed = Entity.collideBoundingBox(entity, movement, bounds, entity.level(), List.of());
			if (Math.abs(allowed.x - movement.x) > COLLISION_EPSILON
					|| Math.abs(allowed.z - movement.z) > COLLISION_EPSILON) {
				return false;
			}

			if (tick == trajectory.flightTicks()) {
				return movement.y < 0.0 && allowed.y > movement.y + COLLISION_EPSILON
						&& Math.abs(bounds.minY + allowed.y - landing.y) <= COLLISION_EPSILON;
			}

			if (Math.abs(allowed.y - movement.y) > COLLISION_EPSILON) {
				return false;
			}

			bounds = bounds.move(allowed);
			if (!hasStandardAirPhysics(entity, bounds)) {
				return false;
			}

			movement = movement.subtract(0.0, entity.getGravity(), 0.0);
		}

		return false;
	}

	@SuppressWarnings("resource")
	private static boolean hasStandardAirPhysics(Sweeper entity, AABB bounds) {
		if (entity.level().containsAnyLiquid(bounds.deflate(COLLISION_EPSILON))) {
			return false;
		}

		try (var states = entity.level().getBlockStates(bounds.deflate(COLLISION_EPSILON))) {
			if (states.anyMatch(state -> state.is(BlockTags.CLIMBABLE) || state.is(Blocks.COBWEB)
					|| state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW))) {
				return false;
			}
		}

		Vec3 center = bounds.getCenter();
		BlockPos position = BlockPos.containing(center.x, bounds.minY, center.z);
		BlockState state = entity.level().getBlockState(position);
		if (state.is(BlockTags.CLIMBABLE)) {
			return false;
		}

		float factor = state.getBlock().getSpeedFactor();
		if (factor == 1.0F) {
			BlockPos below = BlockPos.containing(center.x, bounds.minY - MOVEMENT_BLOCK_BELOW_OFFSET, center.z);
			factor = entity.level().getBlockState(below).getBlock().getSpeedFactor();
		}

		float effectiveFactor = Mth.lerp((float) entity.getAttributeValue(Attributes.MOVEMENT_EFFICIENCY), factor, 1.0F);
		return Math.abs(effectiveFactor - 1.0) <= COLLISION_EPSILON;
	}
}
