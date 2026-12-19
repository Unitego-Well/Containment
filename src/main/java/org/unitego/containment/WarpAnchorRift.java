package org.unitego.containment;

import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

record WarpAnchorRift(ResourceKey<Level> dimension, UUID owner, Vec3 origin,
                      Phase phase, long tick, long generation) implements CustomPacketPayload {
	enum Phase {OPEN, CANCEL, TRANSFER}

	private static final Map<ServerPlayer, Charge> CHARGES = new WeakHashMap<>();
	private static final StreamCodec<ByteBuf, Phase> PHASE_CODEC = StreamCodec.of(
			(buffer, phase) -> ByteBufCodecs.VAR_INT.encode(buffer, phase.ordinal()), WarpAnchorRift::readPhase);
	private static long nextGeneration;

	static final Type<WarpAnchorRift> TYPE = new Type<>(
			Identifier.fromNamespaceAndPath(Containment.ID, "warp_anchor_rift"));
	static final StreamCodec<RegistryFriendlyByteBuf, WarpAnchorRift> CODEC = StreamCodec.composite(
			ResourceKey.streamCodec(Registries.DIMENSION), WarpAnchorRift::dimension,
			UUIDUtil.STREAM_CODEC, WarpAnchorRift::owner,
			Vec3.STREAM_CODEC, WarpAnchorRift::origin,
			PHASE_CODEC, WarpAnchorRift::phase,
			ByteBufCodecs.VAR_LONG, WarpAnchorRift::tick,
			ByteBufCodecs.VAR_LONG, WarpAnchorRift::generation, WarpAnchorRift::new);

	private record Charge(WarpAnchor data, WarpAnchorRift opening) {
	}

	private static Phase readPhase(ByteBuf buffer) {
		var index = ByteBufCodecs.VAR_INT.decode(buffer);
		if (index < 0 || index >= Phase.values().length) {
			throw new DecoderException("Invalid warp anchor rift phase: " + index);
		}
		return Phase.values()[index];
	}

	static void register(RegisterPayloadHandlersEvent event) {
		event.registrar("1").playToClient(TYPE, CODEC);
	}

	static void open(ServerPlayer player, WarpAnchor data) {
		if (data.origin().isEmpty() || data.origin().get().location().isEmpty()) return;
		var source = data.origin().get();
		var level = player.level().getServer().getLevel(source.dimension());
		if (level == null) return;
		var payload = new WarpAnchorRift(source.dimension(), player.getUUID(),
				source.location().get().position(), Phase.OPEN, level.getGameTime(), ++nextGeneration);
		CHARGES.put(player, new Charge(data, payload));
		send(level, payload);
	}

	static void close(ServerPlayer player, WarpAnchor data, Phase phase) {
		var charge = CHARGES.get(player);
		if (charge == null || !charge.data().equals(data)) return;
		var source = player.level().getServer().getLevel(charge.opening().dimension());
		if (source != null) {
			var payload = new WarpAnchorRift(charge.opening().dimension(), player.getUUID(),
					charge.opening().origin(), phase, source.getGameTime(), charge.opening().generation());
			send(source, payload);
		}
		CHARGES.remove(player);
	}

	static void tracking(PlayerEvent.StartTracking event) {
		if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer user) {
			syncTracking(viewer, user);
		}
	}

	private static void syncTracking(ServerPlayer viewer, ServerPlayer user) {
		var charge = CHARGES.get(user);
		if (charge == null || !user.isUsingItem() || !(user.getUseItem().getItem() instanceof WarpAnchorItem)) return;
		PacketDistributor.sendToPlayer(viewer, charge.opening());
	}

	private static void send(ServerLevel level, WarpAnchorRift payload) {
		var chunk = ChunkPos.containing(BlockPos.containing(payload.origin()));
		PacketDistributor.sendToPlayersTrackingChunk(level, chunk, payload);
	}

	@Override
	public Type<WarpAnchorRift> type() {
		return TYPE;
	}
}
