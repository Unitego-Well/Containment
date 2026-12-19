package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.unitego.seedoflight.api.transform.LcTransform;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

final class FruitFlight {
	private static final Identifier VISUAL_TYPE = Identifier.parse("lobecorp:fruit_bullet");
	static final double RANGE = 10;
	private final ServerLevel level;
	private final Violet owner;
	private Vec3 velocity;

	private FruitFlight(ServerLevel level, Violet owner, Vec3 velocity) {
		this.level = level;
		this.owner = owner;
		this.velocity = velocity;
	}

	static void scatter(ServerLevel level, Violet owner, LivingEntity target) {
		if (owner.level() != level || !owner.canReach(target, RANGE)) return;
		var random = owner.getRandom();
		int count = 5 + random.nextInt(3);
		var origin = owner.position().add(0, 1.5, 0);
		var pose = new LcTransform(origin, new Quaternionf(), new Vec3(1, 1, 1));
		var aim = owner.getLookAngle();
		var available = VirtualSpace.whilePresent(level, owner);
		for (int index = 0; index < count; index++) {
			var direction = aim.yRot((float) Math.toRadians((0.5 - random.nextFloat()) * 120));
			double angle = Math.toRadians((random.nextFloat() - 0.3) * 35 + 40);
			var velocity = direction.scale(Math.cos(angle)).add(0, Math.sin(angle), 0).normalize().scale(0.6);
			VirtualSpace.of(level).spawn(pose, 160, available, new FruitFlight(level, owner, velocity)::advance)
					.track(VISUAL_TYPE, 96);
		}
	}

	private boolean advance(VirtualSpace.Node node) {
		var start = node.world().position();
		var end = start.add(velocity);
		if (!level.isLoaded(BlockPos.containing(end))) return false;
		var block = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
		end = block.getLocation();
		LivingEntity nearest = null;
		double distance = Double.POSITIVE_INFINITY;
		for (var target : level.getEntitiesOfClass(LivingEntity.class, new AABB(start, end).inflate(0.2), owner::valid)) {
			var box = target.getBoundingBox().inflate(0.2);
			var contact = box.contains(start) ? start : box.clip(start, end).orElse(null);
			if (contact == null || start.distanceToSqr(contact) >= distance) continue;
			nearest = target;
			distance = start.distanceToSqr(contact);
		}
		if (nearest != null) {
			owner.damage(level, nearest, 8);
			return false;
		}
		if (block.getType() != HitResult.Type.MISS) return false;
		node.moveTo(end);
		level.sendParticles(ParticleTypes.WITCH, end.x, end.y, end.z, 1, 0, 0, 0, 0);
		double drag = level.getFluidState(BlockPos.containing(start)).is(FluidTags.WATER) ? 0.8 : 0.99;
		velocity = velocity.scale(drag * 0.98).add(0, -0.0305 * 0.98, 0);
		return true;
	}
}
