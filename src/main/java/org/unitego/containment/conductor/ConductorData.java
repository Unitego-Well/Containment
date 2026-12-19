package org.unitego.containment.conductor;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.CombatRelations;

import java.util.*;
import java.util.function.Consumer;

/// 指挥家世界目录，持久化队伍、成员摘要、待交付指令和修订号。
public class ConductorData extends SavedData {
	public static final Codec<ConductorData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.unboundedMap(Codec.STRING, TeamSettings.CODEC).fieldOf("team_controls").forGetter(data -> data.teams),
			Codec.unboundedMap(Codec.STRING, Unit.CODEC).fieldOf("members").forGetter(data -> data.units),
			Codec.unboundedMap(Codec.STRING, MemberInfo.CODEC).optionalFieldOf("member_info", Map.of()).forGetter(data -> data.memberInfo),
			Codec.unboundedMap(Codec.STRING, Pending.CODEC).optionalFieldOf("pending", Map.of()).forGetter(data -> data.pending),
			Codec.LONG.optionalFieldOf("revision", 0L).forGetter(data -> data.revision)
	).apply(instance, ConductorData::new));
	/// 指挥家世界目录的存档类型定义。
	private static final SavedDataType<ConductorData> TYPE =
			new SavedDataType<>(Identifier.fromNamespaceAndPath("lobecorp", "conductor_control"), ConductorData::new, CODEC);
	private static final String TEAM_FACTION_PREFIX = "conductor/";
	static final double NATURAL_MOVEMENT_SPEED = -1;
	private final Map<String, TeamSettings> teams;
	private final Map<String, Unit> units;
	private final Map<String, MemberInfo> memberInfo;
	private final Map<String, Pending> pending;
	private final Map<UUID, Mob> loaded = new HashMap<>();
	private final Set<UUID> joining = new HashSet<>();
	private MinecraftServer server;
	private long revision;

	public ConductorData() {
		this(Map.of(), Map.of(), Map.of(), Map.of(), 0L);
	}

	private ConductorData(Map<String, TeamSettings> teams, Map<String, Unit> units, Map<String, MemberInfo> memberInfo,
	                      Map<String, Pending> pending, long revision) {
		this.teams = new LinkedHashMap<>(teams);
		this.units = new LinkedHashMap<>(units);
		this.memberInfo = new LinkedHashMap<>(memberInfo);
		this.pending = new LinkedHashMap<>(pending);
		this.revision = revision;
	}

	public static ConductorData get(MinecraftServer server) {
		if (!ConductorOrders.UNIT.isBound()) throw new IllegalStateException("Standalone conductor is not registered");
		if (!server.isSameThread()) throw new IllegalStateException("Conductor requires the server thread");
		ConductorData data = server.overworld().getDataStorage().computeIfAbsent(TYPE);
		data.server = server;
		return data;
	}

	public static int defaultColor(String name) {
		float hue = Math.floorMod(name.hashCode(), 360) / 360F;
		return Mth.hsvToRgb(hue, 0.75F, 0.95F) & 0xFFFFFF;
	}

	private static String factionId(String team) {
		return TEAM_FACTION_PREFIX + team;
	}

	public Map<String, Team> teams() {
		Map<String, Team> snapshots = new LinkedHashMap<>();
		for (String name : teams.keySet()) {
			snapshots.put(name, team(name));
		}
		return Map.copyOf(snapshots);
	}

	public Map<String, Unit> units() {
		return Map.copyOf(units);
	}

	public boolean forceLoadsChunks(String team) {
		var settings = teams.get(team);
		return settings != null && settings.forceLoad();
	}

	public Team team(String name) {
		TeamSettings settings = teams.get(name);
		if (settings == null) {
			return null;
		}

		Set<String> enemies = new HashSet<>();
		for (String enemy : CombatRelations.get(server).enemiesOf(factionId(name))) {
			enemies.add(enemy.startsWith(TEAM_FACTION_PREFIX) ? enemy.substring(TEAM_FACTION_PREFIX.length()) : enemy);
		}
		return new Team(name, Set.copyOf(enemies), settings.forceLoad(), settings.color());
	}

	public Unit unit(UUID uuid) {
		Mob mob = loaded.get(uuid);
		if (mob != null && !mob.isRemoved() && mob.hasData(ConductorOrders.UNIT)) {
			return mob.getData(ConductorOrders.UNIT).snapshot(mob);
		}

		return units.get(uuid.toString());
	}

	public MemberInfo memberInfo(UUID uuid) {
		return memberInfo.get(uuid.toString());
	}

	/// 持续工作只承认已挂接的当前本体，离线摘要和同 UUID 的旧实例不能执行或结算。
	public Unit current(Mob mob) {
		if (loaded.get(mob.getUUID()) != mob || !mob.hasData(ConductorOrders.UNIT)
				|| mob.level().getEntity(mob.getUUID()) != mob || !ConductorOrders.controllable(mob)) return null;
		var unit = unit(mob.getUUID());
		return teams.containsKey(unit.team()) ? unit : null;
	}

	public Map<String, MemberInfo> memberInfo() {
		return Map.copyOf(memberInfo);
	}

	public void refreshLocations() {
		for (Mob mob : List.copyOf(loaded.values())) {
			if (!mob.isRemoved() && mob.hasData(ConductorOrders.UNIT)) {
				remember(mob);
			}
		}
	}

	public void remember(Mob mob) {
		if (!ConductorOrders.controllable(mob)) {
			return;
		}
		var next = new MemberInfo(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString(),
				mob.getDisplayName().getString(), Position.of(mob.position()));
		if (!next.equals(memberInfo.put(mob.getUUID().toString(), next))) {
			revision++;
			setDirty();
		}
	}

	public void putTeam(String name) {
		if (!teams.containsKey(name)) {
			teams.put(name, new TeamSettings(false, defaultColor(name)));
			CombatRelations.get(server).putFaction(factionId(name), Set.of());
		}
		revision++;
		setDirty();
	}

	public void putTeam(Team team) {
		teams.put(team.name(), new TeamSettings(team.forceLoad(), team.color()));
		Set<String> enemies = new HashSet<>();
		for (String enemy : team.enemies()) {
			enemies.add(factionId(enemy));
		}
		CombatRelations.get(server).putFaction(factionId(team.name()), enemies);
		revision++;
		setDirty();
	}

	public boolean join(Mob mob, String team) {
		UUID id = mob.getUUID();
		if (!teams.containsKey(team) || !ConductorOrders.controllable(mob) || mob.level().getServer() != server
				|| find(id) != mob || unit(id) != null || mob.hasData(ConductorOrders.UNIT)) {
			return false;
		}
		var state = new ConductorUnitData();
		state.team = team;
		state.origin = mob.position();
		state.destination = mob.position();
		if (!joining.add(id)) return false;
		try {
			if (!ConductorOrders.accept(mob, state.snapshot(mob))) return false;
			loaded.put(id, mob);
			pending.remove(id.toString());
			mob.setPersistenceRequired();
			commit(mob);
			return true;
		} finally {
			joining.remove(id);
		}
	}

	public void update(UUID uuid, Consumer<ConductorUnitData> mutation) {
		Mob mob = find(uuid);
		if (mob != null) {
			update(mob, mutation);
			return;
		}
		Unit before = unit(uuid);
		if (before == null) {
			return;
		}
		var state = new ConductorUnitData();
		state.read(before);
		mutation.accept(state);
		if (!teams.containsKey(state.team)) return;
		var next = state.snapshot(before.dimension(), before.chunkX(), before.chunkZ());
		units.put(uuid.toString(), next);
		pending.put(uuid.toString(), new Pending(next, ++revision, false));
		CombatRelations.get(server).assign(uuid, factionId(next.team()), factionId(next.team()));
		setDirty();
	}

	/// 面板只向刚核验过的在线实例下令，离场后不转为离线待交付指令。
	public boolean update(Mob mob, Consumer<ConductorUnitData> mutation) {
		if (find(mob.getUUID()) != mob || !mob.hasData(ConductorOrders.UNIT) || !ConductorOrders.controllable(mob)) {
			return false;
		}
		var state = new ConductorUnitData();
		state.read(mob.getData(ConductorOrders.UNIT).snapshot(mob));
		mutation.accept(state);
		if (!teams.containsKey(state.team) || !ConductorOrders.accept(mob, state.snapshot(mob))) return false;
		commit(mob);
		return true;
	}

	public void commit(Mob mob) {
		if (!mob.hasData(ConductorOrders.UNIT)) {
			return;
		}
		ConductorUnitData state = mob.getData(ConductorOrders.UNIT);
		CombatRelations.get(server).assign(mob.getUUID(), factionId(state.team), factionId(state.team));
		state.revision = ++revision;
		units.put(mob.getUUID().toString(), state.snapshot(mob));
		remember(mob);
		setDirty();
	}

	private Mob find(UUID uuid) {
		Mob cached = loaded.get(uuid);
		if (cached != null && !cached.isRemoved()) {
			return cached;
		}
		if (server != null) {
			for (ServerLevel level : server.getAllLevels()) {
				if (level.getEntity(uuid) instanceof Mob mob && !mob.isRemoved()) {
					return mob;
				}
			}
		}
		return null;
	}

	public boolean acceptsControl(UUID uuid) {
		Mob mob = find(uuid);
		return mob == null || ConductorOrders.controllable(mob);
	}

	public boolean canTarget(UUID uuid, LivingEntity target) {
		Mob mob = find(uuid);
		if (mob != null) return canTarget(mob, target);
		var unit = unit(uuid);
		return unit != null && unit.dimension().equals(target.level().dimension().identifier().toString())
				&& validTarget(uuid, target);
	}

	boolean canTarget(Mob mob, LivingEntity target) {
		return mob.level() == target.level() && validTarget(mob.getUUID(), target) && mob.canAttack(target)
				&& !mob.isAlliedTo(target) && !(mob instanceof CombatParticipant combatant && combatant.isNaturalCombatAlly(target));
	}

	private boolean validTarget(UUID uuid, LivingEntity target) {
		return !uuid.equals(target.getUUID()) && target.isAlive() && !target.isRemoved() && !target.isSpectator()
				&& target.isAttackable() && target.attackable() && !allied(uuid, target.getUUID());
	}

	public void attach(Mob mob) {
		Mob current = loaded.get(mob.getUUID());
		if (current != null && current != mob && !current.isRemoved() && current.level() == mob.level()) return;
		String key = mob.getUUID().toString();
		Pending delivery = pending.get(key);
		if (delivery != null && delivery.released()) {
			ConductorOrders.release(mob);
			pending.remove(key);
			setDirty();
			return;
		}

		if (!mob.hasData(ConductorOrders.UNIT)) {
			return;
		}
		ConductorUnitData state = mob.getData(ConductorOrders.UNIT);
		if (delivery != null) {
			if (delivery.revision() > state.revision) {
				state.read(delivery.value());
				state.revision = delivery.revision();
			}

			pending.remove(key);
		}

		if (!teams.containsKey(state.team)) {
			loaded.put(mob.getUUID(), mob);
			remove(mob.getUUID());
			return;
		}

		var previous = units.get(key);
		boolean changedLevel = previous != null && !previous.dimension().equals(mob.level().dimension().identifier().toString());
		if (changedLevel) state.origin = mob.position();
		if (state.order == OrderType.ATTACK_POINT || state.commandedSkill != null
				|| changedLevel && (state.order == OrderType.MOVE || state.order == OrderType.RETURN
						|| state.order == OrderType.CLEANUP || state.order == OrderType.REASSEMBLE)) {
			state.command(OrderType.NONE, null, mob.position());
			state.moveResult = MoveResult.CANCELED;
		}

		if (!ConductorOrders.accept(mob, state.snapshot(mob))) {
			state.command(OrderType.NONE, null, mob.position());
			state.moveResult = MoveResult.CANCELED;
			mob.setTarget(null);
			mob.getNavigation().stop();
		}

		loaded.put(mob.getUUID(), mob);
		commit(mob);
	}

	public void detach(Mob mob, boolean permanent) {
		Mob current = loaded.get(mob.getUUID());
		if (current != null && current != mob) return;
		if (mob.hasData(ConductorOrders.UNIT)) {
			commit(mob);
		}
		loaded.remove(mob.getUUID());
		if (permanent) {
			CombatRelations.get(server).remove(mob.getUUID());
			String key = mob.getUUID().toString();
			units.remove(key);
			memberInfo.remove(key);
			pending.remove(key);
			ConductorOrders.release(mob);
			revision++;
			setDirty();
		}
	}

	public long revision() {
		return revision;
	}

	public void remove(UUID uuid) {
		CombatRelations.get(server).remove(uuid);
		Unit previous = units.get(uuid.toString());
		Mob mob = find(uuid);
		if (mob != null) {
			ConductorOrders.release(mob);
			pending.remove(uuid.toString());
		} else if (previous != null) {
			pending.put(uuid.toString(), new Pending(previous, ++revision, true));
		}

		loaded.remove(uuid);
		boolean removedUnit = units.remove(uuid.toString()) != null;
		boolean removedInfo = memberInfo.remove(uuid.toString()) != null;
		if (removedUnit || removedInfo) {
			revision++;
			setDirty();
		}
	}

	public boolean allied(UUID first, UUID second) {
		return CombatRelations.get(server).allied(first, second);
	}

	public enum BehaviorState {
		PATROL,
		IDLE,
		GUARD,
		/// 空闲时停在当前位置，追击后不返回原驻守点。
		STANDBY;

		private static BehaviorState fromSerialized(String value) {
			return switch (value) {
				case "FULL" -> IDLE;
				case "COMMAND", "SOFT" -> PATROL;
				default -> valueOf(value);
			};
		}
	}

	public enum CombatBehavior {
		ACTIVE, PASSIVE, NEUTRAL
	}

	public enum ControlMode {
		FULL(BehaviorState.IDLE),
		COMMAND(BehaviorState.PATROL),
		SOFT(BehaviorState.GUARD),
		STANDBY(BehaviorState.STANDBY);

		private final BehaviorState behaviorState;

		ControlMode(BehaviorState behaviorState) {
			this.behaviorState = behaviorState;
		}

		public BehaviorState behaviorState() {
			return behaviorState;
		}
	}

	public enum OrderType {
		NONE,
		MOVE,
		ATTACK,
		ATTACK_POINT,
		RETURN,
		CLEANUP,
		REASSEMBLE;

		private static OrderType fromSerialized(String value) {
			return value.equals("STOP") ? NONE : valueOf(value);
		}
	}

	public enum FormationMode {
		SCATTERED, FORMATION, UNIFORM
	}

	public enum MoveResult {
		NONE, ARRIVED, UNREACHABLE, CANCELED
	}

	public enum AttackState {
		AUTO,
		MANUAL;

		private static AttackState fromSerialized(String value) {
			return switch (value) {
				case "AI" -> AUTO;
				case "BASIC" -> MANUAL;
				default -> valueOf(value);
			};
		}
	}

	private record TeamSettings(boolean forceLoad, int color) {
		private static final Codec<TeamSettings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.BOOL.fieldOf("force_load").forGetter(TeamSettings::forceLoad),
				Codec.INT.fieldOf("color").forGetter(TeamSettings::color)
		).apply(instance, TeamSettings::new));
	}

	public record Team(String name, Set<String> enemies, boolean forceLoad, int color) {
		public static final Codec<Team> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.STRING.fieldOf("name").forGetter(Team::name),
				Codec.STRING.listOf().xmap(Set::copyOf, List::copyOf).fieldOf("enemies").forGetter(Team::enemies),
				Codec.BOOL.fieldOf("force_load").forGetter(Team::forceLoad),
				Codec.INT.optionalFieldOf("color", -1).forGetter(Team::color)
		).apply(instance, Team::new));

		public Team {
			color = color < 0 ? defaultColor(name) : color & 0xFFFFFF;
		}

		public Team withColor(int nextColor) {
			return new Team(name, enemies, forceLoad, nextColor);
		}
	}

	public record Position(double x, double y, double z) {
		public static final Codec<Position> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.DOUBLE.fieldOf("x").forGetter(Position::x),
				Codec.DOUBLE.fieldOf("y").forGetter(Position::y),
				Codec.DOUBLE.fieldOf("z").forGetter(Position::z)
		).apply(instance, Position::new));

		public static Position of(Vec3 position) {
			return new Position(position.x, position.y, position.z);
		}

		public Vec3 vector() {
			return new Vec3(x, y, z);
		}
	}

	public record MemberInfo(String type, String name, Position position) {
		public static final Codec<MemberInfo> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.STRING.fieldOf("type").forGetter(MemberInfo::type),
				Codec.STRING.fieldOf("name").forGetter(MemberInfo::name),
				Position.CODEC.fieldOf("position").forGetter(MemberInfo::position)
		).apply(instance, MemberInfo::new));
	}

	public record Unit(String dimension, String team, BehaviorState behaviorState, OrderType order,
	                   String target, double x, double y, double z, int chunkX, int chunkZ, AttackState attackState,
	                   String commandedSkill, Position origin, MoveResult moveResult, double movementSpeed,
	                   CombatBehavior combatBehavior) {
		public static final Codec<Unit> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.STRING.fieldOf("dimension").forGetter(Unit::dimension),
				Codec.STRING.fieldOf("team").forGetter(Unit::team),
				Codec.STRING.xmap(BehaviorState::fromSerialized, BehaviorState::name).fieldOf("mode").forGetter(Unit::behaviorState),
				Codec.STRING.xmap(OrderType::fromSerialized, OrderType::name).fieldOf("order").forGetter(Unit::order),
				Codec.STRING.fieldOf("target").forGetter(Unit::target),
				Codec.DOUBLE.fieldOf("x").forGetter(Unit::x),
				Codec.DOUBLE.fieldOf("y").forGetter(Unit::y),
				Codec.DOUBLE.fieldOf("z").forGetter(Unit::z),
				Codec.INT.fieldOf("chunk_x").forGetter(Unit::chunkX),
				Codec.INT.fieldOf("chunk_z").forGetter(Unit::chunkZ),
				Codec.STRING.xmap(AttackState::fromSerialized, AttackState::name).optionalFieldOf("attack_mode", AttackState.AUTO).forGetter(Unit::attackState),
				Codec.STRING.optionalFieldOf("commanded_skill", "").forGetter(Unit::commandedSkill),
				Position.CODEC.optionalFieldOf("origin").forGetter(unit -> Optional.ofNullable(unit.origin())),
				Codec.STRING.xmap(MoveResult::valueOf, MoveResult::name).optionalFieldOf("move_result", MoveResult.NONE).forGetter(Unit::moveResult),
				Codec.DOUBLE.optionalFieldOf("movement_speed", NATURAL_MOVEMENT_SPEED).forGetter(Unit::movementSpeed),
				Codec.STRING.xmap(CombatBehavior::valueOf, CombatBehavior::name).optionalFieldOf("combat_behavior")
						.forGetter(unit -> Optional.of(unit.combatBehavior()))
		).apply(instance, Unit::new));

		private Unit(String dimension, String team, BehaviorState behaviorState, OrderType order, String target,
		             double x, double y, double z, int chunkX, int chunkZ, AttackState attackState,
		             String commandedSkill, Optional<Position> origin, MoveResult moveResult, double movementSpeed, Optional<CombatBehavior> combatBehavior) {
			this(dimension, team, behaviorState, order, target, x, y, z, chunkX, chunkZ,
					attackState, commandedSkill, origin.orElse(null), moveResult, movementSpeed,
					combatBehavior.orElse(CombatBehavior.NEUTRAL));
		}

	}

	public record Pending(Unit value, long revision, boolean released) {
		public static final Codec<Pending> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Unit.CODEC.fieldOf("value").forGetter(Pending::value),
				Codec.LONG.fieldOf("revision").forGetter(Pending::revision),
				Codec.BOOL.fieldOf("released").forGetter(Pending::released)
		).apply(instance, Pending::new));
	}
}
