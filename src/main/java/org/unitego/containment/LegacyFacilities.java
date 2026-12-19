package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class LegacyFacilities extends SavedData {
	private static final Codec<Map<UUID, CompoundTag>> ENTRIES = Codec.unboundedMap(UUIDUtil.STRING_CODEC, CompoundTag.CODEC);
	static final SavedDataType<LegacyFacilities> TYPE = new SavedDataType<>(
			Identifier.parse("lobecorp:containment_facilities"), () -> new LegacyFacilities(new CompoundTag()),
			CompoundTag.CODEC.xmap(LegacyFacilities::new, data -> data.source));
	private final CompoundTag source;
	private final Map<UUID, CompoundTag> facilities;
	private final Map<UUID, CompoundTag> units;
	private final Map<UUID, Map<UUID, CompoundTag>> specimens = new HashMap<>();

	LegacyFacilities(CompoundTag source) {
		this.source = source;
		facilities = new HashMap<>(source.read("facilities", ENTRIES).orElse(Map.of()));
		units = source.read("units", ENTRIES).orElse(Map.of());
		var specimenOwners = new HashMap<UUID, UUID>();
		var entityOwners = new HashMap<UUID, UUID>();
		var conflicts = new HashSet<UUID>();
		facilities.forEach((facility, account) -> {
			var entries = account.read("specimens", ENTRIES).orElse(Map.of());
			if (account.contains("specimens") && (account.getCompound("specimens").isEmpty()
					|| entries.size() != account.getCompoundOrEmpty("specimens").size())) conflicts.add(facility);
			specimens.put(facility, entries);
			entries.forEach((id, data) -> {
				checkOwner(specimenOwners, conflicts, id, facility);
				if (data.contains("entity")) data.read("entity", UUIDUtil.CODEC).ifPresentOrElse(
						entity -> checkOwner(entityOwners, conflicts, entity, facility), () -> conflicts.add(facility));
			});
		});
		for (var conflict : conflicts) {
			facilities.remove(conflict);
			specimens.remove(conflict);
		}
	}

	private static void checkOwner(Map<UUID, UUID> owners, Set<UUID> conflicts, UUID id, UUID facility) {
		var existing = owners.putIfAbsent(id, facility);
		if (existing != null) {
			conflicts.add(existing);
			conflicts.add(facility);
		}
	}

	static LegacyFacilities read(MinecraftServer server) {
		return server.overworld().getDataStorage().get(TYPE);
	}

	boolean importAccount(MinecraftServer server, UUID facility, UUID owner) {
		var account = facilities.get(facility);
		return account != null && FacilityLedger.get(server).importAccount(facility, owner, account, ToolPrograms.current(server), this);
	}

	Optional<FacilityVisit> visit(UUID facility, CompoundTag account) {
		var visit = account.getCompoundOrEmpty("intake").getCompoundOrEmpty("visit");
		var id = visit.read("id", UUIDUtil.CODEC).orElse(null);
		var unit = visit.read("unit", UUIDUtil.CODEC).orElse(null);
		var species = visit.read("definition", Identifier.CODEC).orElse(null);
		if (id == null || unit == null || species == null || !units.containsKey(unit)) return Optional.empty();
		var binding = units.get(unit);
		if (binding.read("facility", UUIDUtil.CODEC).filter(facility::equals).isEmpty()) return Optional.empty();
		return binding.read("position", GlobalPos.CODEC)
				.map(position -> new FacilityVisit(id, facility, 0, new StationNode.Link(position, unit), species))
				.filter(pending -> pending.matches(facility, 0));
	}

	Map<UUID, RoomOccupancy> rooms(UUID facility, UUID owner) {
		var occupied = new HashMap<UUID, RoomOccupancy>();
		var account = facilities.get(facility);
		if (account == null || account.read("supervisor", UUIDUtil.CODEC).filter(owner::equals).isEmpty()) return occupied;
		var conflicts = new HashSet<UUID>();
		specimens.get(facility).forEach((specimen, record) -> {
			var state = record.getStringOr("state", "");
			boolean reviving = "REVIVING".equals(state);
			if (!reviving && !"CONTAINED".equals(state) && !"BREACHED".equals(state)) return;
			var unit = record.read("unit_id", UUIDUtil.CODEC).orElse(null);
			var position = record.read("unit", GlobalPos.CODEC).orElse(null);
			var binding = unit == null ? null : units.get(unit);
			long revision = record.getLongOr("claim_version", -1);
			var entity = record.read("entity", UUIDUtil.CODEC).orElse(reviving ? specimen : null);
			var species = record.read("definition", Identifier.CODEC);
			if (unit == null || binding == null || position == null || entity == null || revision < 0 || revision == Long.MAX_VALUE
					|| species.isEmpty() || record.getIntOr("qliphoth", -1) < 0
					|| binding.read("position", GlobalPos.CODEC).filter(position::equals).isEmpty()
					|| binding.read("facility", UUIDUtil.CODEC).filter(facility::equals).isEmpty()) return;
			var entry = new RoomOccupancy(new StationNode.Link(position, unit), specimen, entity, revision, false,
					"BREACHED".equals(state) ? Optional.empty() : species);
			if (occupied.putIfAbsent(unit, entry) != null) conflicts.add(unit);
		});
		conflicts.forEach(occupied::remove);
		return occupied;
	}

	long unloadedRooms(UUID owner, Set<UUID> imported) {
		long total = 0;
		for (var facility : facilities.keySet()) {
			if (!imported.contains(facility)) total += rooms(facility, owner).size();
		}
		return total;
	}

	private Map<UUID, CompoundTag> wildSlots() {
		var slots = new HashMap<UUID, CompoundTag>();
		for (var slot : source.read("wild_slots", CompoundTag.CODEC.listOf()).orElse(List.of())) {
			slot.read("specimen_id", UUIDUtil.CODEC).ifPresent(id -> slots.merge(id, slot, (first, second) -> new CompoundTag()));
		}
		return slots;
	}

	void importWild(WildClaims ledger) {
		var slots = wildSlots();
		specimens.forEach((facility, entries) -> entries.forEach((id, data) -> {
			var state = data.getStringOr("state", "");
			boolean shell = "WILD_EGG_SHELL".equals(state);
			if (!shell && !"WILD_ACTIVE".equals(state)) return;
			var entity = data.read("entity", UUIDUtil.CODEC).orElse(null);
			var type = data.read("definition", Identifier.CODEC).orElse(null);
			var slot = slots.get(id);
			long expires = data.getLongOr("wild_shell_expire_game_time", 0);
			var region = slot == null ? Optional.<WildClaims.Region>empty() : slot.read("region", WildClaims.Region.CODEC);
			if (type == null || entity == null || (!shell || expires > 0) && region.isEmpty()) return;
			if (slot != null && (slot.getLongOr("claim_version", -1) < 0 || slot.getLongOr("claim_version", -1) > data.getLongOr("claim_version", -1)
					|| slot.getLongOr("shell_expire_game_time", 0) != expires)) return;
			var origin = data.read("unit", GlobalPos.CODEC).flatMap(pos -> data.read("unit_id", UUIDUtil.CODEC).map(unit -> new StationNode.Link(pos, unit)));
			ledger.insert(id, new WildClaims.Claim(facility, type, entity, data.getLongOr("claim_version", -1), shell, expires, region, origin));
		}));
	}

	Map<UUID, LegacyDeliveries.Pending> deliveries(WildClaims claims, long now) {
		var slots = wildSlots();
		var result = new HashMap<UUID, LegacyDeliveries.Pending>();
		facilities.forEach((facility, account) -> {
			var owner = account.read("supervisor", UUIDUtil.CODEC).orElse(null);
			if (owner == null) return;
			specimens.get(facility).forEach((id, data) -> {
				boolean shell = data.getBooleanOr("pending_shell_spawn", false);
				if (shell == data.getBooleanOr("pending_recovery_drop", false) || data.contains("entity")) return;
				if (!(shell ? "WILD_EGG_SHELL" : "DORMANT_EGG").equals(data.getStringOr("state", ""))) return;
				var position = data.read("last_position", GlobalPos.CODEC).orElse(null);
				var type = data.read("definition", Identifier.CODEC).orElse(null);
				long version = data.getLongOr("claim_version", -1);
				if (position == null || type == null || version < 0 || version >= Long.MAX_VALUE - 1) return;
				var pending = new LegacyDeliveries.Pending(facility, owner, type, position, version, shell);
				if (shell) {
					long expiry = data.getLongOr("wild_shell_expire_game_time", 0);
					var slot = slots.get(id);
					if (expiry < 0 || expiry > 0 && expiry <= now || (slot != null) != (expiry > 0)) return;
					var region = slot == null ? Optional.<WildClaims.Region>empty() : slot.read("region", WildClaims.Region.CODEC);
					if (slot != null && (region.isEmpty() || slot.getLongOr("claim_version", -1) != version
							|| slot.getLongOr("shell_expire_game_time", -1) != expiry)) return;
					var origin = data.read("unit", GlobalPos.CODEC).flatMap(pos -> data.read("unit_id", UUIDUtil.CODEC)
							.map(unit -> new StationNode.Link(pos, unit)));
					var claim = new WildClaims.Claim(facility, type, pending.identity(id), version, true, expiry, region, origin);
					if (claims.insert(id, claim)) claims.setDirty();
					else if (!claim.equals(claims.find(id, now))) return;
				}
				result.put(id, pending);
			});
		});
		return result;
	}

	LegacyFixtures fixtures(StationNode.Link link, UUID facility) {
		var unit = units.get(link.unit());
		if (unit == null || unit.read("facility", UUIDUtil.CODEC).filter(facility::equals).isEmpty()
				|| unit.read("position", GlobalPos.CODEC).filter(link.position()::equals).isEmpty()) return null;
		return new LegacyFixtures(link, unit);
	}

	record Recovery(UUID specimen, Identifier species, Optional<UUID> entity, long deadline, boolean relocating) {
		Recovery(UUID specimen, Identifier species, Optional<UUID> entity, long deadline) {
			this(specimen, species, entity, deadline, entity.isPresent());
		}
		static final Codec<Recovery> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("specimen").forGetter(Recovery::specimen),
				Identifier.CODEC.fieldOf("species").forGetter(Recovery::species),
				UUIDUtil.CODEC.optionalFieldOf("entity").forGetter(Recovery::entity),
				Codec.LONG.fieldOf("deadline").forGetter(Recovery::deadline),
				Codec.BOOL.optionalFieldOf("relocating").forGetter(value -> Optional.of(value.relocating()))
		).apply(fields, (specimen, species, entity, deadline, relocating) ->
				new Recovery(specimen, species, entity, deadline, relocating.orElse(entity.isPresent()))));
	}

	record Core(UUID owner, StationNode.Claim claim, long revision, int counter, long cooldown, UUID breached, Recovery recovery) {}

	Optional<Core> core(MinecraftServer server, UUID facility, UUID id, GlobalPos position, UUID specimenId) {
		var unit = units.get(id);
		var account = facilities.get(facility);
		if (unit == null || account == null || unit.read("position", GlobalPos.CODEC).filter(position::equals).isEmpty()
				|| unit.read("facility", UUIDUtil.CODEC).filter(facility::equals).isEmpty()) return Optional.empty();
		var owner = account.read("supervisor", UUIDUtil.CODEC).orElse(null);
		if (owner == null) return Optional.empty();
		long cooldown = unit.getLongOr("suppressor_cooldown", 0);
		StationNode.Claim claim = null;
		UUID breached = null;
		Recovery recovery = null;
		long version = 0;
		int counter = -1;
		if (specimenId != null) {
			var subject = specimens.get(facility).get(specimenId);
			if (subject == null) return Optional.empty();
			var state = subject.getStringOr("state", "");
			if (subject.read("unit", GlobalPos.CODEC).filter(position::equals).isEmpty()
					|| subject.read("unit_id", UUIDUtil.CODEC).filter(id::equals).isEmpty()) return Optional.empty();
			var entity = subject.read("entity", UUIDUtil.CODEC).orElse(null);
			var species = subject.read("definition", Identifier.CODEC).orElse(null);
			version = subject.getLongOr("claim_version", -1);
			counter = subject.getIntOr("qliphoth", -1);
			if (species == null || version < 0 || version == Long.MAX_VALUE || counter < 0) return Optional.empty();
			if ("REVIVING".equals(state) || "RELOCATING".equals(state)) {
				boolean relocating = "RELOCATING".equals(state);
				long deadline = subject.getLongOr(relocating ? "migration_expire_game_time" : "revive_expire_game_time", 0);
				if (deadline < 0 || relocating && entity == null || version >= Long.MAX_VALUE - 1) return Optional.empty();
				recovery = new Recovery(specimenId, species, Optional.ofNullable(entity), deadline, relocating);
			} else if (!"DORMANT_EGG".equals(state) && !"WILD_EGG_SHELL".equals(state)) {
				if (entity == null) return Optional.empty();
				if ("BREACHED".equals(state)) breached = entity;
				else if ("CONTAINED".equals(state)) claim = new StationNode.Claim(entity, species);
				else return Optional.empty();
			}
		}
		return FacilityLedger.get(server).importAccount(facility, owner, account, ToolPrograms.current(server), this)
				? Optional.of(new Core(owner, claim, version, counter, cooldown, breached, recovery)) : Optional.empty();
	}

	Optional<StationNode.Link> station(UUID owner, UUID binding, GlobalPos station, boolean terminal) {
		StationNode.Link found = null;
		for (var entry : units.entrySet()) {
			if (terminal && !entry.getKey().equals(binding)) continue;
			var account = entry.getValue().read("facility", UUIDUtil.CODEC).orElse(null);
			if (account == null || !terminal && !account.equals(binding)) continue;
			var facility = facilities.get(account);
			if (facility == null || facility.read("supervisor", UUIDUtil.CODEC).filter(owner::equals).isEmpty()) continue;
			var pos = entry.getValue().read("position", GlobalPos.CODEC).orElse(null);
			if (pos == null || pos.dimension() != station.dimension() || pos.pos().distSqr(station.pos()) > 32 * 32) continue;
			if (found != null) return Optional.empty();
			found = new StationNode.Link(pos, entry.getKey());
		}
		return Optional.ofNullable(found);
	}
}
