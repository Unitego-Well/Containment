package org.unitego.containment;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.unitego.seedoflight.api.horde.HordeWave;

import java.util.Comparator;
import java.util.List;

public final class ChallengeWaves {
	private static final int LIMIT = 8;
	private static final DeferredRegister<AttachmentType<?>> TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Containment.ID);
	private static final DeferredHolder<AttachmentType<?>, AttachmentType<List<HordeWave>>> WAVES = TYPES.register("challenge_waves",
			() -> AttachmentType.<List<HordeWave>>builder(() -> List.of())
					.sync((holder, player) -> holder == player, HordeWave.CODEC.apply(ByteBufCodecs.list(LIMIT))
							.map(List::copyOf, List::copyOf)).build());

	private ChallengeWaves() {}

	static void init(IEventBus bus) { TYPES.register(bus); }

	public static List<HordeWave> current(Player player) {
		var waves = player.getExistingDataOrNull(WAVES);
		return waves == null ? List.of() : waves;
	}

	public static void publish(ServerPlayer player, List<HordeWave> scenes) {
		var level = player.level();
		var dimension = level.dimension().identifier();
		var visible = scenes.stream().filter(wave -> wave.visible(dimension, player.position(), level.getGameTime()))
				.sorted(Comparator.comparingDouble((HordeWave wave) -> wave.via().distToCenterSqr(player.position()))
						.thenComparing(HordeWave::id)).limit(LIMIT).sorted(Comparator.comparing(HordeWave::id)).toList();
		if (visible.equals(current(player))) return;
		if (visible.isEmpty()) player.removeData(WAVES);
		else player.setData(WAVES, visible);
	}
}
