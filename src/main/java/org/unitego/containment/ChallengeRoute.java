package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.horde.HordeSamplingUtil;

import java.util.function.Predicate;

record ChallengeRoute(GlobalPos start, BlockPos via, BlockPos end) {
	private static final int MAX_SEGMENT = 64;
	static final Codec<ChallengeRoute> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			GlobalPos.CODEC.fieldOf("start").forGetter(ChallengeRoute::start),
			BlockPos.CODEC.fieldOf("via").forGetter(ChallengeRoute::via),
			BlockPos.CODEC.fieldOf("end").forGetter(ChallengeRoute::end)
	).apply(fields, ChallengeRoute::new));

	static ChallengeRoute create(ResourceKey<Level> dimension, BlockPos station, Direction direction, Mode mode) {
		var origin = station.relative(direction, 2);
		var start = GlobalPos.of(dimension, origin);
		if (mode == Mode.TRACE) {
			var via = origin.relative(direction, 10).relative(direction.getClockWise(), 4);
			return new ChallengeRoute(start, via, via.relative(direction, 12));
		}
		var end = origin.relative(direction, mode == Mode.MIRROR ? 32 : 16);
		return new ChallengeRoute(start, end, end);
	}

	boolean valid() {
		return !start.pos().equals(via) && withinRange(start.pos(), via) && withinRange(via, end);
	}

	Vec3 directionAt(Vec3 point) {
		var origin = Vec3.atCenterOf(start.pos());
		var bend = Vec3.atCenterOf(via);
		var finish = Vec3.atCenterOf(end);
		if (!via.equals(end) && HordeSamplingUtil.segmentDistanceSqr(point, bend, finish)
				< HordeSamplingUtil.segmentDistanceSqr(point, origin, bend)) return finish.subtract(bend).normalize();
		return bend.subtract(origin).normalize();
	}

	private static boolean withinRange(BlockPos from, BlockPos to) {
		return from.distSqr(to) <= MAX_SEGMENT * MAX_SEGMENT && from.distManhattan(to) <= MAX_SEGMENT;
	}

	boolean available(Predicate<BlockPos> check) {
		return valid() && segment(start.pos(), via, check) && (via.equals(end) || segment(via, end, check));
	}

	private static boolean segment(BlockPos from, BlockPos to, Predicate<BlockPos> check) {
		if (!check.test(from)) return false;
		int steps = from.distManhattan(to);
		var first = Vec3.atCenterOf(from);
		var last = Vec3.atCenterOf(to);
		for (int index = 1; index <= steps; index++) {
			if (!check.test(BlockPos.containing(first.lerp(last, (double) index / steps)))) return false;
		}
		return true;
	}
}
