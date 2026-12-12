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

import java.util.function.Predicate;

record ChallengeRoute(GlobalPos start, BlockPos via, BlockPos end) {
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

	boolean available(Predicate<BlockPos> check) {
		return segment(start.pos(), via, check) && (via.equals(end) || segment(via, end, check));
	}

	private static boolean segment(BlockPos from, BlockPos to, Predicate<BlockPos> check) {
		int steps = from.distManhattan(to);
		if (steps > 64 || !check.test(from)) return false;
		var first = Vec3.atCenterOf(from);
		var last = Vec3.atCenterOf(to);
		for (int index = 1; index <= steps; index++) {
			if (!check.test(BlockPos.containing(first.lerp(last, (double) index / steps)))) return false;
		}
		return true;
	}
}
