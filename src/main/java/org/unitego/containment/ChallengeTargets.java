package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.unitego.containment.Challenges.Run;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// 同维度、同模式的线路共用一次战斗。最大生命决定的名额则按目标 UUID 跨模式合计。
final class ChallengeTargets {
	private static final TagKey<EntityType<?>> INDIGO = TagKey.create(Registries.ENTITY_TYPE,
			Identifier.parse("lobecorp:ordeal/indigo"));
	private static final int CORRIDOR_MARGIN = 8;
	private static final int CREATES_PER_TICK = 2;
	private static final int ATTEMPTS_PER_TICK = 16;
	private final Challenges state;
	private final Map<Key, Assignment> assignments = new HashMap<>();

	ChallengeTargets(Challenges state) { this.state = state; }

	private record Key(ResourceKey<Level> dimension, Mode mode, UUID target) {
		static final Codec<Key> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(Key::dimension),
				Mode.CODEC.fieldOf("mode").forGetter(Key::mode), UUIDUtil.CODEC.fieldOf("target").forGetter(Key::target)
		).apply(fields, Key::new));

		boolean matches(Run run) {
			return run != null && run.mode() == mode && run.route().start().dimension().equals(dimension);
		}
	}

	private static final class Assignment {
		static final Codec<Assignment> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				Key.CODEC.fieldOf("key").forGetter(value -> value.key),
				Codec.intRange(1, 72000).fieldOf("interval").forGetter(value -> value.interval),
				Codec.intRange(1, Integer.MAX_VALUE).fieldOf("quota").forGetter(value -> value.quota),
				Codec.BOOL.fieldOf("engaged").forGetter(value -> value.engaged),
				Codec.intRange(0, 71999).fieldOf("fight_ticks").forGetter(value -> value.fightTicks),
				Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC).fieldOf("members").forGetter(value -> value.members)
		).apply(fields, Assignment::new));

		final Key key;
		final int interval;
		final Map<UUID, UUID> members;
		int quota;
		boolean engaged;
		boolean restoring;
		int fightTicks;
		int reservations;

		Assignment(Key key, int interval, int quota, boolean engaged, int fightTicks, Map<UUID, UUID> members) {
			this.key = key;
			this.interval = interval;
			this.quota = quota;
			this.engaged = engaged;
			this.fightTicks = fightTicks;
			this.members = new HashMap<>(members);
		}

		int occupied() { return members.size() + reservations; }

		void reinforce(int maximum) {
			quota = (int) Math.min(maximum, (long) quota + 1);
			fightTicks = 0;
		}
	}

	static int maximumQuota(float maxHealth) {
		return Math.clamp(Math.round(maxHealth / 40.0), 2, Integer.MAX_VALUE);
	}

	void load(CompoundTag saved) {
		var claimed = new HashSet<UUID>();
		for (var tag : saved.getListOrEmpty("targets")) {
			try {
				var entry = Assignment.CODEC.parse(NbtOps.INSTANCE, tag).result().orElse(null);
				if (entry == null || entry.fightTicks >= entry.interval || !entry.engaged && entry.fightTicks > 0
						|| assignments.containsKey(entry.key)) continue;
				entry.members.entrySet().removeIf(member -> !entry.key.matches(state.run(member.getValue()))
						|| member.getKey().equals(entry.key.target) || !claimed.add(member.getKey()));
				entry.restoring = true;
				assignments.put(entry.key, entry);
			} catch (IllegalArgumentException ignored) {
				// 旧模式名称或单个成员 UUID 损坏时隔离这一项。
			}
		}
	}

	void save(CompoundTag saved) {
		if (assignments.isEmpty()) return;
		var list = new ListTag();
		for (var entry : assignments.values()) list.add(Assignment.CODEC.encodeStart(NbtOps.INSTANCE, entry).getOrThrow());
		saved.put("targets", list);
	}

	private static boolean eligible(ServerLevel level, LivingEntity target) {
		return target.level() == level && target.isAlive() && !target.isRemoved() && target.isAttackable()
				&& target.attackable() && !target.isSpectator() && !(target instanceof Player player && player.isCreative())
				&& !(target instanceof Sweeper || target instanceof Remains || target instanceof Violet) && !target.is(INDIGO);
	}

	private static double radius(Run run) { return run.rules().width() * 0.5 + CORRIDOR_MARGIN; }

	private static boolean covers(UUID event, Run run, LivingEntity target) {
		double radius = radius(run);
		return run.wave(event).distanceToSqr(target.position()) <= radius * radius;
	}

	private record Candidate(Key key, UUID event, ServerLevel level, Run run, LivingEntity target, double distance) {
		private static final Comparator<Candidate> NEAREST = Comparator.comparingDouble(Candidate::distance)
				.thenComparing(Candidate::event).thenComparing(candidate -> candidate.key.target);
	}

	private static void discover(ServerLevel level, UUID event, Run run, Map<Key, Candidate> result) {
		var wave = run.wave(event);
		double radius = radius(run);
		var bounds = new AABB(wave.start()).minmax(new AABB(wave.via())).minmax(new AABB(wave.end())).inflate(radius);
		for (var target : level.getEntitiesOfClass(LivingEntity.class, bounds)) {
			if (!eligible(level, target)) continue;
			double distance = wave.distanceToSqr(target.position());
			if (distance > radius * radius) continue;
			var key = new Key(level.dimension(), run.mode(), target.getUUID());
			var candidate = new Candidate(key, event, level, run, target, distance);
			result.merge(key, candidate, (first, second) -> Candidate.NEAREST.compare(first, second) <= 0 ? first : second);
		}
	}

	private int occupied(UUID target) {
		int count = 0;
		for (var entry : assignments.values()) {
			if (entry.key.target.equals(target)) count += entry.occupied();
		}
		return count;
	}

	private int assigned(Candidate candidate) {
		var entry = assignments.get(candidate.key);
		return entry == null ? 0 : entry.occupied();
	}

	private boolean available(Candidate candidate) {
		return available(candidate, occupied(candidate.key.target));
	}

	private boolean available(Candidate candidate, int occupied) {
		var entry = assignments.get(candidate.key);
		return (entry == null || entry.occupied() < entry.quota) && occupied < maximumQuota(candidate.target.getMaxHealth());
	}

	private List<Candidate> candidates(ServerLevel level, UUID event, Run run) {
		var result = new HashMap<Key, Candidate>();
		discover(level, event, run, result);
		return result.values().stream().filter(this::available).sorted(Comparator.comparingInt(this::assigned)
				.thenComparing(Candidate.NEAREST)).toList();
	}

	Sweeper first(ServerLevel level, UUID event, Run run) {
		for (var candidate : candidates(level, event, run)) {
			var mob = acquire(candidate, null);
			if (mob != null) return mob;
		}
		return null;
	}

	private Sweeper acquire(Candidate candidate, Sweeper existing) {
		var target = candidate.target;
		var rules = candidate.run.rules();
		if (!available(candidate) || candidate.level.getEntity(candidate.key.target) != target
				|| !eligible(candidate.level, target) || !covers(candidate.event, candidate.run, target)) return null;
		boolean created = !assignments.containsKey(candidate.key);
		var entry = assignments.computeIfAbsent(candidate.key, key -> new Assignment(key, rules.reinforceTicks(),
				Math.min(rules.quota(), maximumQuota(target.getMaxHealth())), false, 0, Map.of()));
		// 生成回调可能同步启动另一场挑战，入场结果确定前先占用目标名额。
		entry.reservations++;
		try {
			var member = existing;
			if (member == null) {
				member = Sweeper.spawn(candidate.level, candidate.event, candidate.run, target, entry.members.size());
				if (member == null) return null;
			}
			if (!member.isAlive() || member.isRemoved() || candidate.level.getEntity(member.getUUID()) != member
					|| !candidate.event.equals(member.challenge()) || !eligible(candidate.level, target)
					|| !member.bindTarget(target, candidate.key.mode) || !candidate.key.target.equals(member.challengeTarget())
					|| candidate.level.getEntity(candidate.key.target) != target || !covers(candidate.event, candidate.run, target)
					|| occupied(candidate.key.target) > maximumQuota(target.getMaxHealth())) {
				if (existing == null) member.discard();
				return null;
			}
			entry.members.put(member.getUUID(), candidate.event);
			state.setDirty();
			return member;
		} finally {
			entry.reservations--;
			if (created && entry.occupied() == 0) assignments.remove(candidate.key, entry);
		}
	}

	private Assignment assignment(Sweeper member) {
		var run = state.run(member.challenge());
		if (run == null || member.challengeTarget() == null) return null;
		var key = new Key(run.route().start().dimension(), run.mode(), member.challengeTarget());
		var entry = assignments.get(key);
		return entry != null && member.challenge().equals(entry.members.get(member.getUUID())) ? entry : null;
	}

	boolean restore(ServerLevel level, Run run, Sweeper member) {
		if (level.getEntity(member.getUUID()) != member) return false;
		if (member.challengeTarget() == null) {
			// 早期独立存档只有 Challenge。使用原本体占用一个空位，不能继承旧批次的时间或战斗状态。
			for (var candidate : candidates(level, member.challenge(), run)) {
				if (acquire(candidate, member) != null) return true;
			}
			return false;
		}
		var entry = assignment(member);
		if (entry == null) return false;
		var entity = level.getEntity(member.challengeTarget());
		if (entity == null && waitingForTarget(level, entry)) return true;
		entry.restoring = false;
		return entity instanceof LivingEntity target && eligible(level, target)
				&& covers(member.challenge(), run, target) && member.bindTarget(target, run.mode());
	}

	private static boolean waitingForTarget(ServerLevel level, Assignment entry) {
		// 重启时存档和出生区块可能先于玩家入场。只在首次恢复期间等待，正常离场立即释放。
		if (!entry.restoring || !level.players().isEmpty()) return false;
		for (var world : level.getServer().getAllLevels()) {
			if (world.getEntity(entry.key.target) != null) return false;
		}
		return true;
	}

	void engage(Sweeper member) {
		var entry = assignment(member);
		if (entry != null && !entry.engaged) {
			entry.engaged = true;
			state.setDirty();
		}
	}

	void release(Sweeper member, boolean died) {
		var entry = assignment(member);
		if (entry == null) return;
		entry.members.remove(member.getUUID());
		if (died && member.level().getEntity(entry.key.target) instanceof LivingEntity target) {
			entry.reinforce(maximumQuota(target.getMaxHealth()));
		} else if (entry.occupied() == 0 && state.run(member.challenge()).spawned() == 0) {
			assignments.remove(entry.key);
		}
		state.setDirty();
	}

	private Map<UUID, Integer> refresh(MinecraftServer server, Map<UUID, Run> runs) {
		var retained = new HashMap<UUID, Integer>();
		var ordered = assignments.values().stream().sorted(Comparator.comparing(entry -> entry.key.mode.id)).toList();
		for (var entry : ordered) {
			var key = entry.key;
			var level = server.getLevel(key.dimension);
			var entity = level == null ? null : level.getEntity(key.target);
			if (level != null && entity == null && waitingForTarget(level, entry)
					&& runs.values().stream().anyMatch(key::matches)) {
				retained.merge(key.target, entry.occupied(), Integer::sum);
				continue;
			}
			entry.restoring = false;
			if (!(entity instanceof LivingEntity target) || !eligible(level, target)
					|| runs.entrySet().stream().noneMatch(run -> key.matches(run.getValue())
					&& covers(run.getKey(), run.getValue(), target))) {
				assignments.remove(key);
				if (level != null) {
					for (var member : entry.members.keySet()) discard(level, entry, member);
				}
				state.setDirty();
				continue;
			}
			int maximum = maximumQuota(target.getMaxHealth());
			if (entry.quota > maximum) {
				entry.quota = maximum;
				state.setDirty();
			}
			int free = Math.min(entry.quota, maximum - retained.getOrDefault(key.target, 0));
			boolean present = retain(level, entry, target, free);
			retained.merge(key.target, entry.occupied(), Integer::sum);
			if (present && entry.engaged) {
				if (++entry.fightTicks >= entry.interval) entry.reinforce(maximum);
				state.setDirty();
			}
		}
		return retained;
	}

	private boolean retain(ServerLevel level, Assignment entry, LivingEntity target, int free) {
		boolean present = false;
		for (var member : entry.members.keySet().stream().sorted().toList()) {
			var event = entry.members.get(member);
			var run = state.run(event);
			var loaded = level.getEntity(member);
			// 暂时卸载的本体仍占位，只有已加载的存活成员推进战斗时钟。
			boolean matches = loaded == null || loaded instanceof Sweeper mob && mob.isAlive() && !mob.isRemoved()
					&& event.equals(mob.challenge()) && entry.key.target.equals(mob.challengeTarget());
			if (free > 0 && matches && entry.key.matches(run) && covers(event, run, target)) {
				free--;
				present |= loaded != null;
			} else {
				discard(level, entry, member);
				entry.members.remove(member);
				state.setDirty();
			}
		}
		return present;
	}

	private static void discard(ServerLevel level, Assignment entry, UUID member) {
		if (level.getEntity(member) instanceof Sweeper mob && mob.isAlive()
				&& entry.key.target.equals(mob.challengeTarget()) && entry.members.get(member).equals(mob.challenge())) {
			mob.discard();
		}
	}

	void tick(MinecraftServer server, Map<UUID, Run> runs) {
		var occupied = refresh(server, runs);
		var candidates = new HashMap<Key, Candidate>();
		runs.forEach((event, run) -> {
			var level = server.getLevel(run.route().start().dimension());
			if (level != null && run.spawned() > 0 && run.route().available(pos -> Challenges.available(level, pos))) {
				discover(level, event, run, candidates);
			}
		});
		var pending = new ArrayList<>(candidates.values());
		pending.removeIf(candidate -> !available(candidate, occupied.getOrDefault(candidate.key.target, 0)));
		pending.sort(Comparator.comparingInt(this::assigned).thenComparing(Candidate.NEAREST));
		var attempts = new HashMap<ServerLevel, Integer>();
		var created = new HashMap<ServerLevel, Integer>();
		for (var candidate : pending) {
			if (created.getOrDefault(candidate.level, 0) >= CREATES_PER_TICK
					|| attempts.merge(candidate.level, 1, Integer::sum) > ATTEMPTS_PER_TICK) continue;
			if (acquire(candidate, null) != null) created.merge(candidate.level, 1, Integer::sum);
		}
	}
}
