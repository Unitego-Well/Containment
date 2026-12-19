package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.horde.HordeWave;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Challenges extends SavedData {
	private static final UUID NIL = new UUID(0, 0);

	record Active(UUID id, Mode mode, long elapsed) {}

	record Run(UUID owner, UUID facility, long shift, Mode mode, ChallengeRoute route, ChallengeRules rules,
	           long expires, long next, int spawned) {
		static final Codec<Run> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("owner").forGetter(Run::owner), UUIDUtil.CODEC.fieldOf("facility").forGetter(Run::facility),
				Codec.LONG.fieldOf("shift").forGetter(Run::shift), Mode.CODEC.fieldOf("mode").forGetter(Run::mode),
				ChallengeRoute.CODEC.fieldOf("route").forGetter(Run::route), ChallengeRules.CODEC.fieldOf("rules").forGetter(Run::rules),
				Codec.LONG.fieldOf("expires").forGetter(Run::expires), Codec.LONG.fieldOf("next").forGetter(Run::next),
				Codec.intRange(0, 100).fieldOf("spawned").forGetter(Run::spawned)
		).apply(fields, Run::new));

		private boolean restorable() {
			if (owner.equals(NIL) || facility.equals(NIL) || shift < 0 || !rules.enabled()) return false;
			if (spawned < 1 || spawned > rules.quota() * rules.multiplier()) return false;
			if (expires < rules.duration() || next < rules.reinforceTicks()) return false;
			long lastWave = next - rules.reinforceTicks();
			return lastWave >= startedAt() && lastWave < expires && route.valid();
		}

		private long startedAt() { return expires - rules.duration(); }

		boolean active(FacilityLedger ledger, long now) {
			if (now < next - rules.reinforceTicks() || now >= expires || ledger.intake(owner, facility) == null) return false;
			long revision = ledger.shiftRevision(facility);
			return mode == Mode.ORDEAL ? shift == revision && ledger.active(owner, facility) : shift <= revision;
		}

		int remaining() { return Math.max(0, rules.quota() * rules.multiplier() - spawned); }

		HordeWave wave(UUID id) {
			return new HordeWave(id, route.start().dimension().identifier(), route.start().pos(), route.via(), route.end(),
					rules.width(), startedAt(), expires);
		}
	}

	static final Codec<Challenges> CODEC = CompoundTag.CODEC.xmap(Challenges::load, Challenges::save);
	static final SavedDataType<Challenges> TYPE = new SavedDataType<>(Identifier.parse("containment:challenges"),
			() -> new Challenges(Map.of()), CODEC);
	private final Map<UUID, Run> runs;

	Challenges(Map<UUID, Run> runs) { this.runs = new HashMap<>(runs); }

	private static Challenges load(CompoundTag saved) {
		var runs = new HashMap<UUID, Run>();
		for (var key : saved.keySet()) {
			try {
				var id = UUID.fromString(key);
				if (id.equals(NIL) || !id.toString().equals(key)) continue;
				Run.CODEC.parse(NbtOps.INSTANCE, saved.get(key)).result().filter(Run::restorable)
						.ifPresent(run -> runs.put(id, run));
			} catch (IllegalArgumentException ignored) {
				// UUID 和模式解析都可能直接抛异常，逐条隔离，保留其余设施的挑战。
			}
		}
		return new Challenges(runs);
	}

	private CompoundTag save() {
		var saved = new CompoundTag();
		runs.forEach((id, run) -> saved.store(id.toString(), Run.CODEC, run));
		return saved;
	}

	static Challenges get(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}

	Run run(UUID id) { return runs.get(id); }

	static List<Active> active(MinecraftServer server) {
		var level = server.overworld();
		var storage = level.getDataStorage();
		var state = storage.get(TYPE);
		if (state == null || state.runs.isEmpty()) return List.of();
		var ledger = storage.get(FacilityLedger.TYPE);
		if (ledger == null) return List.of();
		long now = level.getGameTime();
		var result = new ArrayList<Active>();
		state.runs.forEach((id, run) -> {
			// 首名参与者生成期间已有临时记录，成功记账后才对外可见。
			if (run.spawned > 0 && run.active(ledger, now)) {
				result.add(new Active(id, run.mode, now - run.startedAt()));
			}
		});
		result.sort(Comparator.comparing(Active::id));
		return result;
	}

	static boolean archive(ServerPlayer player, BlockPos station, UUID facility, Mode mode) {
		if (mode == Mode.ORDEAL || !player.isAlive() || player.isSpectator() || !station.closerToCenterThan(player.position(), 8)) return false;
		var level = player.level();
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		var owner = player.getUUID();
		if (ledger.intake(owner, facility) == null || mode == Mode.MEMORY && ledger.archives(owner, facility).isEmpty()) return false;
		var inventory = player.getInventory();
		int payment = -1;
		if (mode == Mode.TRACE) {
			for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
				if (inventory.getItem(slot).is(FacilityBlocks.TRACE.get())) { payment = slot; break; }
			}
			if (payment == -1) return false;
		}
		var rules = ChallengeSettings.get(server, mode);
		return rules.enabled() && get(server).start(level, station, facility, owner, mode, rules, player, payment);
	}

	static void ordeal(ServerLevel level, StationNode core, FacilityLedger ledger) {
		var server = level.getServer();
		var rules = ChallengeSettings.get(server, Mode.ORDEAL);
		if (!rules.enabled() || !ledger.eligible(core.owner(), core.facility(), rules.meltdownThreshold())) return;
		get(server).start(level, core.getBlockPos(), core.facility(), core.owner(), Mode.ORDEAL, rules, null, -1);
	}

	private boolean start(ServerLevel level, BlockPos station, UUID facility, UUID owner, Mode mode,
	                      ChallengeRules rules, ServerPlayer player, int payment) {
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		long now = server.overworld().getGameTime();
		boolean ordeal = mode == Mode.ORDEAL;
		for (var run : runs.values()) {
			if ((run.mode == Mode.ORDEAL) == ordeal && run.facility.equals(facility) && run.active(ledger, now)) return false;
		}
		var id = UUID.randomUUID();
		for (var direction : Direction.Plane.HORIZONTAL) {
			var route = ChallengeRoute.create(level.dimension(), station, direction, mode);
			if (!route.available(pos -> available(level, pos))) continue;
			var run = new Run(owner, facility, ledger.shiftRevision(facility), mode, route, rules, now + rules.duration(), now, 0);
			runs.put(id, run);
			boolean accepted = false;
			try {
				var first = Sweeper.spawn(level, id, run, 0);
				if (first == null) continue;
				if (ordeal && !ledger.markOrdeal(owner, facility, run.shift, rules.meltdownThreshold())
						|| payment >= 0 && !player.getInventory().getItem(payment).is(FacilityBlocks.TRACE.get())) {
					first.discard();
					return false;
				}
				if (payment >= 0) {
					player.getInventory().removeItem(payment, 1);
					player.getInventory().setChanged();
				}
				accepted = true;
				reinforce(level, id, run, now, 1);
				var supervisor = server.getPlayerList().getPlayer(owner);
				if (supervisor != null) supervisor.sendSystemMessage(StationDialogs.text("challenge_started", run.mode.id.toString(), rules.duration() / 20));
				return true;
			} finally {
				if (!accepted) runs.remove(id);
			}
		}
		return false;
	}

	static boolean available(ServerLevel level, BlockPos pos) {
		return level.isLoaded(pos) && level.getWorldBorder().isWithinBounds(pos) && !level.isOutsideBuildHeight(pos);
	}

	private void reinforce(ServerLevel level, UUID id, Run run, long now, int count) {
		int wave = Math.min(run.rules.quota(), run.remaining());
		for (int index = count; index < wave; index++) {
			if (Sweeper.spawn(level, id, run, index) != null) count++;
		}
		runs.put(id, new Run(run.owner, run.facility, run.shift, run.mode, run.route, run.rules, run.expires,
				now + run.rules.reinforceTicks(), run.spawned + count));
		setDirty();
	}

	static void tick(ServerTickEvent.Post event) {
		var server = event.getServer();
		if (server.getTickCount() % 20 != 0) return;
		var state = server.overworld().getDataStorage().get(TYPE);
		if (state == null || state.runs.isEmpty()) return;
		var ledger = FacilityLedger.get(server);
		long now = server.overworld().getGameTime();
		for (var id : List.copyOf(state.runs.keySet())) {
			var run = state.run(id);
			if (!run.active(ledger, now)) {
				state.runs.remove(id);
				state.setDirty();
			} else if (run.remaining() > 0 && now >= run.next) {
				var level = server.getLevel(run.route.start().dimension());
				if (level != null && run.route.available(pos -> available(level, pos))) state.reinforce(level, id, run, now, 0);
			}
		}
		var scenes = state.runs.entrySet().stream().map(entry -> entry.getValue().wave(entry.getKey())).toList();
		for (var player : server.getPlayerList().getPlayers()) ChallengeWaves.publish(player, scenes);
	}
}
