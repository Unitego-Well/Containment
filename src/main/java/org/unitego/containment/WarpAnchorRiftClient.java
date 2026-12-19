package org.unitego.containment;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.unitego.seedoflight.api.client.CutRenderer;
import org.unitego.seedoflight.api.client.WorldEffects;
import org.unitego.seedoflight.api.volume.SdfCapsule;
import org.unitego.seedoflight.api.volume.SdfOutline;
import org.unitego.seedoflight.api.volume.SdfPlacement;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class WarpAnchorRiftClient {
	private static final int CHARGE_TICKS = 100;
	private static final int CLOSE_TICKS = 11;
	private static final Identifier EFFECT = Identifier.parse("lobecorp:prototypes/spacetime_rift");
	private static final SdfOutline FALLBACK = new SdfOutline(
			new SdfCapsule(new Vec3(0, -1.5, 0), new Vec3(0, 1.5, 0), 0.08).compile(),
			List.of(new Vec3(0, -1.5, 0), new Vec3(0, -1.0, 0), new Vec3(0, -0.5, 0),
					new Vec3(0, 0, 0), new Vec3(0, 0.5, 0), new Vec3(0, 1.0, 0), new Vec3(0, 1.5, 0)));
	private static final Map<UUID, Active> ACTIVE = new HashMap<>();
	private static final Map<UUID, Long> HIGHEST_GENERATIONS = new HashMap<>();

	private static final class Active {
		private final Level level;
		private final Vec3 origin;
		private final long startedAt;
		private final long generation;
		private boolean closing;
		private double closeFrom;
		private long closeStartedAt;
		private boolean photon;

		private Active(Level level, WarpAnchorRift event) {
			this.level = level;
			origin = event.origin();
			startedAt = event.tick();
			generation = event.generation();
		}

		private double openness(long tick) {
			if (!closing) return Math.clamp(tick - startedAt, 0, CHARGE_TICKS) / (double) CHARGE_TICKS;
			return closeFrom * (1 - Math.clamp(tick - closeStartedAt, 0, CLOSE_TICKS) / (double) CLOSE_TICKS);
		}

		private void close(double opening, long tick) {
			if (closing) return;
			closing = true;
			closeFrom = opening;
			closeStartedAt = tick;
		}
	}

	private WarpAnchorRiftClient() {
	}

	static void receive(Level level, WarpAnchorRift event) {
		if (event.phase() == WarpAnchorRift.Phase.OPEN) {
			var highest = HIGHEST_GENERATIONS.get(event.owner());
			if (highest != null && event.generation() <= highest) return;
			HIGHEST_GENERATIONS.put(event.owner(), event.generation());
			var active = new Active(level, event);
			var opening = active.openness(level.getGameTime());
			var remaining = (int) Math.clamp(CHARGE_TICKS - (long) Math.round(opening * CHARGE_TICKS)
					+ CLOSE_TICKS, 1, CHARGE_TICKS + CLOSE_TICKS);
			active.photon = WorldEffects.play(EFFECT, placement(active, opening), remaining);
			ACTIVE.put(event.owner(), active);
			return;
		}

		var active = ACTIVE.get(event.owner());
		if (active == null || active.generation != event.generation() || active.level != level) return;
		active.close(event.phase() == WarpAnchorRift.Phase.TRANSFER ? 1 : active.openness(level.getGameTime()),
				level.getGameTime());
	}

	static void tick() {
		var level = Minecraft.getInstance().level;
		if (level == null) {
			clear();
			return;
		}
		long tick = level.getGameTime();
		Iterator<Map.Entry<UUID, Active>> iterator = ACTIVE.entrySet().iterator();
		while (iterator.hasNext()) {
			var active = iterator.next().getValue();
			if (active.level != level) {
				iterator.remove();
				continue;
			}
			if (active.closing && tick - active.closeStartedAt >= CLOSE_TICKS) {
				iterator.remove();
				continue;
			}
			if (!active.photon) {
				CutRenderer.show(FALLBACK, placement(active, active.openness(tick)), ParticleTypes.PORTAL);
			}
		}
	}

	private static SdfPlacement placement(Active active, double openness) {
		return new SdfPlacement(active.origin.add(0, 0.025, 0), new Quaternionf(), 0.8 + 0.2 * openness);
	}

	static void clear() {
		ACTIVE.clear();
		HIGHEST_GENERATIONS.clear();
	}
}
