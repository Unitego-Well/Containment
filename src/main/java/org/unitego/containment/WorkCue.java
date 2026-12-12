package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;

record WorkCue(UUID unit, UUID token, Identifier work, BlockPos focus) implements CustomPacketPayload {
	static final Type<WorkCue> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Containment.ID, "work_cue"));
	private static final StreamCodec<RegistryFriendlyByteBuf, WorkCue> CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, WorkCue::unit, UUIDUtil.STREAM_CODEC, WorkCue::token,
			Identifier.STREAM_CODEC, WorkCue::work, BlockPos.STREAM_CODEC, WorkCue::focus, WorkCue::new);

	static void register(RegisterPayloadHandlersEvent event) {
		event.registrar("1").playBidirectional(TYPE, CODEC, (cue, context) -> {
			if (context.player() instanceof ServerPlayer player) {
				WorkPrograms.current(player.level().getServer()).queue.respond(player, cue);
			}
		});
	}

	@Override public Type<WorkCue> type() { return TYPE; }
}
