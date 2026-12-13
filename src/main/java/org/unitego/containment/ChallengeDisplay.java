package org.unitego.containment;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.unitego.seedoflight.api.client.GeoAssets;
import org.unitego.seedoflight.api.client.horde.HordeBatch;
import org.unitego.seedoflight.api.client.horde.HordeVisualDefinition;
import org.unitego.seedoflight.api.client.horde.RegionBox;
import org.unitego.seedoflight.api.horde.HordeWave;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@EventBusSubscriber(modid = Containment.ID, value = Dist.CLIENT)
public final class ChallengeDisplay {
	private static final boolean ENABLED = Containment.STANDALONE && ModList.get().isLoaded("geckolib") && !ModList.get().isLoaded("iris");
	private static final Map<String, RegionBox> OBSTACLES = new LinkedHashMap<>();
	private static HordeBatch batch;
	private static ClientLevel world;
	private static long lastTick = Long.MIN_VALUE;
	private static List<HordeWave> previous = List.of();
	private static List<HordeWave> visible = List.of();
	private static boolean failed;
	private static int submitted;

	private ChallengeDisplay() {}

	public static int submitted() { return submitted; }

	@SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

	private static void clear() {
		if (batch != null) batch.close();
		batch = null;
		world = null;
		lastTick = Long.MIN_VALUE;
		previous = List.of();
		visible = List.of();
		OBSTACLES.clear();
		failed = false;
		submitted = 0;
	}

	@SubscribeEvent public static void draw(RenderLevelStageEvent.AfterOpaqueFeatures event) {
		if (!ENABLED) return;
		var game = Minecraft.getInstance();
		var level = game.level;
		if (level != world) clear();
		if (level == null || game.player == null || failed) return;
		world = level;
		long tick = level.getGameTime();
		var scenes = ChallengeWaves.current(game.player);
		if (scenes.isEmpty()) {
			if (batch != null) clear();
			return;
		}
		try {
			if (lastTick != tick || previous != scenes) {
				lastTick = tick;
				previous = scenes;
				visible = scenes.stream().filter(scene -> scene.visible(level.dimension().identifier(), game.player.position(), tick)).toList();
				OBSTACLES.clear();
				if (visible.isEmpty()) {
					if (batch != null) clear();
					return;
				}
				for (var player : level.players()) {
					if (!player.isSpectator()) OBSTACLES.put(player.getStringUUID(), RegionBox.forEntity(player.getBoundingBox()));
				}
				for (var mob : level.getEntitiesOfClass(Sweeper.class, game.player.getBoundingBox().inflate(64))) {
					OBSTACLES.put(mob.getStringUUID(), RegionBox.forMember(mob.getBoundingBox()));
				}
			}
			if (visible.isEmpty()) return;
			if (batch == null) {
				var model = Identifier.parse("lobecorp:entity/sweeper_a");
				batch = new HordeBatch(new HordeVisualDefinition(model, model, "run", GeoAssets.texture(model)));
			}
			submitted = batch.draw(visible, OBSTACLES, event.getModelViewMatrix(), tick + game.getDeltaTracker().getGameTimeDeltaPartialTick(false));
		} catch (RuntimeException exception) {
			clear();
			world = level;
			failed = true;
			LogUtils.getLogger().error("Horde rendering failed, keeping physical participants", exception);
		}
	}
}
