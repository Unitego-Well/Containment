package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.unitego.seedoflight.api.containment.FacilityService.Progress;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

final class FacilityLedger extends SavedData {
	static final int TRAINING_LIMIT = 111;
	private static final Codec<Set<Identifier>> IDS = Identifier.CODEC.listOf().xmap(Set::copyOf, List::copyOf);
	private record Research(long points, Set<Identifier> stages, Set<Identifier> blueprints, int observations) {
		static final Research EMPTY = new Research(0, Set.of(), Set.of(), 0);
		static final Codec<Research> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				Codec.LONG.fieldOf("points").forGetter(Research::points),
				IDS.fieldOf("archive_stages").forGetter(Research::stages),
				IDS.fieldOf("blueprints").forGetter(Research::blueprints),
				Codec.intRange(0, 2).optionalFieldOf("observations", 0).forGetter(Research::observations)
		).apply(fields, Research::new));

		Research {
			if (points < 0) throw new IllegalArgumentException("Negative research balance");
			stages = Set.copyOf(stages);
			blueprints = Set.copyOf(blueprints);
		}
	}

	private static final Codec<Map<UUID, RoomOccupancy>> OCCUPANCY = Codec.unboundedMap(UUIDUtil.STRING_CODEC, RoomOccupancy.CODEC);

	private static final class Account {
		static final Codec<Account> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("supervisor").forGetter(account -> account.supervisor),
				Codec.LONG.fieldOf("target").forGetter(account -> account.target),
				Codec.LONG.fieldOf("pending_energy").forGetter(account -> account.pending),
				Codec.LONG.fieldOf("settled_energy").forGetter(account -> account.settled),
				Codec.unboundedMap(Identifier.CODEC, Research.CODEC).fieldOf("research").forGetter(account -> account.research),
				Codec.LONG.optionalFieldOf("next_meltdown", 0L).forGetter(account -> account.nextMeltdown),
				Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.LONG).optionalFieldOf("meltdowns", Map.of()).forGetter(account -> account.meltdowns),
				Intake.CODEC.optionalFieldOf("intake").forGetter(account -> Optional.of(account.intake)),
				Codec.LONG.optionalFieldOf("shift_revision", 0L).forGetter(account -> account.shiftRevision),
				Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("meltdown_level", 0).forGetter(account -> account.meltdownLevel),
				Codec.BOOL.optionalFieldOf("ordeal_triggered", false).forGetter(account -> account.ordealTriggered),
				IncidentBook.CODEC.optionalFieldOf("incidents").forGetter(account -> Optional.of(account.incidents)),
				OCCUPANCY.optionalFieldOf("rooms", Map.of()).forGetter(account -> account.rooms),
				CoreRecovery.CODEC.optionalFieldOf("core_recovery").forGetter(account -> Optional.of(account.recovery)),
				FacilityVisit.CODEC.lenientOptionalFieldOf("visit").forGetter(account -> Optional.ofNullable(account.visit))
		).apply(fields, Account::new));

		final UUID supervisor;
		final Map<Identifier, Research> research;
		long target;
		long pending;
		long settled;
		long shiftRevision;
		int meltdownLevel;
		boolean ordealTriggered;
		final IncidentBook incidents;
		final Map<UUID, RoomOccupancy> rooms;
		// 首次使用的空核心没有占用记录。这里只保留本次加载过的链接，使用前由服务端重新解析。
		final Set<StationNode.Link> cores = new LinkedHashSet<>();
		FacilityVisit visit;
		final CoreRecovery recovery;
		long nextMeltdown;
		final Map<UUID, Long> meltdowns;
		final Intake intake;

		Account(UUID supervisor, long target, long pending, long settled, Map<Identifier, Research> research,
		        long nextMeltdown, Map<UUID, Long> meltdowns, Optional<Intake> intake, long revision, int meltdownLevel, boolean triggered,
		        Optional<IncidentBook> incidents, Map<UUID, RoomOccupancy> rooms, Optional<CoreRecovery> recovery,
		        Optional<FacilityVisit> visit) {
			if (target < 0 || pending < 0 || settled < 0 || pending > Long.MAX_VALUE - settled || target == 0 && pending != 0) {
				throw new IllegalArgumentException("Invalid facility balances");
			}
			this.supervisor = supervisor;
			this.target = target;
			this.pending = pending;
			this.settled = settled;
			this.research = new HashMap<>(research);
			this.nextMeltdown = nextMeltdown;
			this.shiftRevision = revision;
			this.meltdownLevel = meltdownLevel;
			this.ordealTriggered = triggered;
			this.incidents = incidents.orElseGet(IncidentBook::new);
			this.rooms = new HashMap<>(rooms);
			this.recovery = recovery.orElseGet(CoreRecovery::new);
			this.meltdowns = new HashMap<>(meltdowns);
			this.intake = intake.orElseGet(Intake::new);
			this.visit = target > 0 ? visit.orElse(null) : null;
		}

		Research research(Identifier species) { return research.getOrDefault(species, Research.EMPTY); }

		Set<Identifier> researchSpecies() {
			var species = new TreeSet<>(research.keySet());
			intake.collectSpecies(species);
			for (var room : rooms.values()) {
				if (room.vacant()) continue;
				if (room.species().isPresent()) {
					species.add(room.species().get());
					continue;
				}
				var breach = incidents.escaped(room.entity());
				if (breach == null) breach = incidents.recall(room.entity(), room.core().position());
				if (breach != null && breach.matches(room)) species.add(breach.species());
			}
			return species;
		}
	}

	static final Codec<FacilityLedger> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Account.CODEC)
			.xmap(FacilityLedger::new, ledger -> ledger.accounts);
	static final SavedDataType<FacilityLedger> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(Containment.ID, "facilities"), () -> new FacilityLedger(Map.of()), CODEC);
	private final Map<UUID, Account> accounts;
	// Live loans survive replacement of the resource listeners until the next server tick retires them.
	final Map<UUID, ToolPrograms.Lease> toolLeases = new HashMap<>();

	private FacilityLedger(Map<UUID, Account> accounts) {
		this.accounts = new HashMap<>(accounts);
		accounts.forEach((id, account) -> {
			var visit = account.visit;
			if (visit != null && (!visit.matches(id, account.shiftRevision) || account.recovery.closed(visit.core().unit())
					|| account.intake.egg(visit.id()) != null)) account.visit = null;
		});
	}
	FacilityLedger() { this(Map.of()); }

	static FacilityLedger get(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}
	boolean importAccount(UUID id, UUID supervisor, CompoundTag source, ToolPrograms tools, LegacyFacilities legacy) {
		if (accounts.containsKey(id)) return owned(supervisor, id) != null;
		if (source.read("supervisor", UUIDUtil.CODEC).filter(supervisor::equals).isEmpty()) return false;
		long target = source.getBooleanOr("shift_active", false) ? source.getLongOr("energy_target", -1) : 0;
		long pending = source.getLongOr("pending_shift_energy", -1);
		long settled = source.getLongOr("settled_energy", -1);
		var research = source.read("research", Codec.unboundedMap(Identifier.CODEC, Research.CODEC)).orElse(null);
		if (research == null || target < 0 || pending < 0 || settled < 0 || pending > Long.MAX_VALUE - settled
				|| target == 0 && (pending != 0 || source.getBooleanOr("shift_active", false))) return false;
		var entries = new HashMap<>(research);
		entries.replaceAll((species, entry) -> {
			var tool = tools.get(species);
			if (tool == null) return entry;
			int used = (int) Math.min(2, entry.points);
			for (var stage : tool.stages()) if (entry.stages.contains(stage.id())) used += (int) Math.min(2 - used, stage.points());
			return new Research(entry.points, entry.stages, entry.blueprints, used);
		});
		var deadlines = new HashMap<UUID, Long>();
		var specimens = source.getCompoundOrEmpty("specimens");
		for (var key : specimens.keySet()) {
			var specimen = specimens.getCompoundOrEmpty(key);
			long deadline = specimen.getLongOr("meltdown_expire_game_time", 0);
			if (target > 0 && deadline > 0) specimen.read("unit_id", UUIDUtil.CODEC).ifPresent(unit -> deadlines.put(unit, deadline));
		}
		var intake = Intake.readLegacy(source);
		var visit = legacy.visit(id, source).filter(pendingVisit -> intake.egg(pendingVisit.id()) == null);
		accounts.put(id, new Account(supervisor, target, pending, settled, entries, source.getLongOr("next_meltdown_game_time", 0),
				deadlines, Optional.of(intake), 0, Math.max(0, source.getIntOr("meltdown_level", 0)), source.getBooleanOr("ordeal_triggered", false),
				Optional.of(IncidentBook.legacy(source)), legacy.rooms(id, supervisor), Optional.empty(), visit));
		setDirty();
		return true;
	}

	UUID create(UUID supervisor) {
		UUID id = UUID.randomUUID();
		accounts.put(id, new Account(supervisor, 0, 0, 0, Map.of(), 0, Map.of(), Optional.empty(), 0, 0, false,
				Optional.empty(), Map.of(), Optional.empty(), Optional.empty()));
		setDirty();
		return id;
	}

	private Account owned(UUID supervisor, UUID id) {
		var account = accounts.get(id);
		return account != null && account.supervisor.equals(supervisor) ? account : null;
	}

	RoomOccupancy occupancy(UUID id, UUID unit) {
		var account = accounts.get(id);
		return account == null ? null : account.rooms.get(unit);
	}
	boolean removed(UUID id, StationNode.Link core) {
		var account = accounts.get(id);
		return account != null && account.recovery.removed(core);
	}

	void rememberCore(UUID owner, UUID id, StationNode.Link core) {
		var account = owned(owner, id);
		if (account != null && !account.recovery.closed(core.unit())) account.cores.add(core);
	}

	boolean vacant(UUID id, StationNode.Link core, long version) {
		var account = accounts.get(id);
		if (account == null || !account.cores.contains(core)) return false;
		for (var other : accounts.values()) {
			if (other.recovery.closed(core.unit())) return false;
			var room = other.rooms.get(core.unit());
			if (room != null && (!room.vacant() || other != account || !room.core().equals(core) || room.revision() > version)) return false;
		}
		return true;
	}

	private boolean hasCapacity(Account account, LegacyFacilities legacy) {
		long supervised = 0;
		for (var other : accounts.values()) {
			if (!account.supervisor.equals(other.supervisor)) continue;
			long occupied = other.rooms.values().stream().filter(room -> !room.vacant()).count();
			if (other == account && occupied >= ContainmentConfig.facilityCapacity()) return false;
			supervised += occupied;
		}
		if (legacy != null) supervised += legacy.unloadedRooms(account.supervisor, accounts.keySet());
		return supervised < ContainmentConfig.supervisorCapacity();
	}

	boolean canAdmit(UUID owner, UUID id, RoomOccupancy next, LegacyFacilities legacy) {
		var account = owned(owner, id);
		if (account == null || next.vacant()) return false;
		return accepts(account, next, legacy, true);
	}

	boolean restoreRoom(UUID owner, UUID id, RoomOccupancy entry) {
		var account = owned(owner, id);
		if (account == null || !accepts(account, entry, null, false)) return false;
		occupy(id, entry);
		return true;
	}

	private boolean accepts(Account account, RoomOccupancy next, LegacyFacilities legacy, boolean checkCapacity) {
		for (var other : accounts.values()) {
			if (other.recovery.closed(next.core().unit()) || other.intake.egg(next.specimen()) != null) return false;
			for (var current : other.rooms.values()) {
				if (current.vacant()) continue;
				if (current.core().unit().equals(next.core().unit())) {
					if (account != other || !current.core().equals(next.core()) || !current.specimen().equals(next.specimen())
							|| next.revision() < current.revision()) return false;
					continue;
				}
				if (current.specimen().equals(next.specimen()) || current.entity().equals(next.entity())) return false;
			}
		}
		var current = account.rooms.get(next.core().unit());
		if (current != null) {
			if (!current.vacant()) return true;
			if (!current.core().equals(next.core()) || current.revision() >= next.revision()) return false;
		}
		return !checkCapacity || hasCapacity(account, legacy);
	}

	void occupy(UUID id, RoomOccupancy next) {
		var account = accounts.get(id);
		if (!next.equals(account.rooms.put(next.core().unit(), next))) setDirty();
	}

	boolean releaseRoom(UUID id, RoomOccupancy expected) {
		var account = accounts.get(id);
		if (account == null || expected.vacant()
				|| !account.rooms.replace(expected.core().unit(), expected, expected.release())) return false;
		setDirty();
		return true;
	}

	boolean release(ServerLevel world, UUID owner, UUID id, RoomOccupancy expected, Identifier species) {
		var account = owned(owner, id);
		if (account == null || expected.vacant() || !expected.equals(account.rooms.get(expected.core().unit()))) return false;
		return account.recovery.depart(world, id, new CoreRecovery.Departure(expected, species, false), () -> releaseRoom(id, expected));
	}

	boolean removeCore(ServerLevel world, UUID owner, UUID id, StationNode.Link core, RoomOccupancy expected,
	                   Identifier species, boolean hasEntity) {
		var account = owned(owner, id);
		if (account == null || account.recovery.closed(core.unit())) return false;
		var current = account.rooms.get(core.unit());
		if (current != null && !current.core().equals(core)) return false;
		if (expected == null) {
			if (current != null && !current.vacant()) return false;
		} else {
			if (!expected.equals(current) || expected.vacant()) return false;
			if (species == null) {
				var recall = account.incidents.recall(expected.entity(), core.position());
				var breach = recall == null ? account.incidents.escaped(expected.entity()) : recall;
				if (breach == null || !breach.matches(expected)) return false;
				if (recall != null && !recover(world, account, id, expected, recall.species(), false, core.position())) return false;
			} else if (!recover(world, account, id, expected, species, hasEntity, core.position())) return false;
		}
		account.recovery.close(core);
		account.cores.remove(core);
		if (account.visit != null && account.visit.core().equals(core)) account.visit = null;
		account.incidents.cancel();
		account.meltdowns.remove(core.unit());
		setDirty();
		account.recovery.deliver(world.getServer(), id, owner, this);
		return true;
	}

	private boolean recover(ServerLevel world, Account account, UUID id, RoomOccupancy room, Identifier species,
	                        boolean hasEntity, GlobalPos destination) {
		var server = world.getServer();
		if (room.revision() >= Long.MAX_VALUE - 2 || account.recovery.pending(room.specimen())
				|| WildClaims.get(server).find(room.specimen(), server.overworld().getGameTime()) != null) return false;
		for (var other : accounts.values()) {
			if (other.intake.egg(room.specimen()) != null) return false;
		}
		var egg = new Intake.Egg(species, room.specimen(), room.revision() + 1, false, Optional.empty(), Optional.empty());
		Runnable commit = () -> {
			releaseRoom(id, room);
			account.intake.recover(egg);
			account.recovery.queue(id, account.supervisor, destination, egg);
		};
		if (hasEntity) return account.recovery.depart(world, id, new CoreRecovery.Departure(room, species, true), commit);
		commit.run();
		return true;
	}

	void recallRemoved(MinecraftServer server, UUID id) {
		var account = accounts.get(id);
		for (var room : account.rooms.values()) {
			if (room.vacant() || !account.recovery.removed(room.core())) continue;
			var recall = account.incidents.recall(room.entity(), room.core().position());
			if (recall != null && recall.matches(room)) {
				recover(server.overworld(), account, id, room, recall.species(), false, room.core().position());
			}
		}
	}

	boolean recallBreached(ServerLevel level, UUID specimen, WildClaims.Claim claim, GlobalPos death) {
		if (claim.origin().isPresent() || !canShell(specimen, claim)) return false;
		var id = claim.facility();
		var account = accounts.get(id);
		var room = roomForEntity(id, specimen, claim.entity());
		if (room == null || !room.equals(account.rooms.get(room.core().unit()))
				|| room.revision() >= Long.MAX_VALUE - 2 || account.recovery.pending(specimen)) return false;
		var server = level.getServer();
		var core = room.core();
		boolean removed = account.recovery.removed(core);
		if (removed) {
			if (!recover(level, account, id, room, claim.species(), false, death)) return false;
		} else {
			long now = server.overworld().getGameTime();
			if (account.recovery.closed(core.unit()) || now > Long.MAX_VALUE - IncidentBook.REVIVAL_TICKS) return false;
			account.incidents.scheduleRevival(claim.entity(), now + IncidentBook.REVIVAL_TICKS);
			occupy(id, room.reviving());
		}
		clearDeadline(id, core.unit());
		suppress(id, claim.entity(), FacilitySettings.get(server).incidents().birdResearch());
		if (removed) {
			account.recovery.deliver(server, id, account.supervisor, this);
		} else {
			var origin = server.getLevel(core.position().dimension());
			var node = origin == null ? null : core.resolve(origin, account.supervisor);
			if (node != null && id.equals(node.facility())) node.applyRecall(this);
		}
		return true;
	}

	void deliverRecoveries(MinecraftServer server) {
		for (var id : List.copyOf(accounts.keySet())) {
			var account = accounts.get(id);
			account.recovery.deliver(server, id, account.supervisor, this);
		}
	}

	boolean retireOnJoin(UUID issuer, LivingEntity subject) {
		var candidates = issuer == null ? accounts.keySet() : Set.of(issuer);
		for (var id : candidates) {
			var account = accounts.get(id);
			if (account == null) continue;
			if (account.incidents.retired(subject, id)) return true;
			var departure = account.recovery.take(id, subject);
			if (departure == null) continue;
			setDirty();
			if (!departure.discard()) departure.unbind(subject);
			return departure.discard();
		}
		return false;
	}

	private RoomOccupancy roomForEntity(UUID id, UUID specimen, UUID entity) {
		var account = accounts.get(id);
		if (account == null) return null;
		for (var current : account.rooms.values()) {
			if (!current.vacant() && current.specimen().equals(specimen) && current.entity().equals(entity)) return current;
		}
		return null;
	}

	boolean containsEntity(UUID entity) {
		for (var account : accounts.values()) {
			for (var current : account.rooms.values()) {
				if (!current.vacant() && current.entity().equals(entity)) return true;
			}
		}
		return false;
	}

	WildClaims.Claim legacyBreach(UUID specimen, UUID entity, Identifier species) {
		WildClaims.Claim found = null;
		for (var entry : accounts.entrySet()) {
			var breach = entry.getValue().incidents.escaped(entity);
			if (breach == null) continue;
			if (found != null || breach.revision() < 0 || !specimen.equals(breach.specimen())
					|| !species.equals(breach.species())) return null;
			found = new WildClaims.Claim(entry.getKey(), species, entity, breach.revision(), false, 0,
					Optional.empty(), Optional.empty());
		}
		return found;
	}

	boolean canShell(UUID specimen, WildClaims.Claim claim) {
		var account = accounts.get(claim.facility());
		if (account == null || claim.version() < 0 || claim.shell()) return false;
		for (var other : accounts.values()) {
			if (other.intake.egg(specimen) != null) return false;
		}
		var breach = account.incidents.escaped(claim.entity());
		if (claim.origin().isPresent()) {
			var link = claim.origin().get();
			if (account.recovery.closed(link.unit()) || breach != null) return false;
			var previous = account.rooms.get(link.unit());
			if (previous == null) return !containsEntity(claim.entity());
			return previous.matches(new RoomOccupancy(link, specimen, claim.entity(), claim.version(), false,
					Optional.of(claim.species())));
		}
		if (breach == null || !breach.specimen().equals(specimen) || !breach.species().equals(claim.species())) return false;
		var previous = roomForEntity(claim.facility(), specimen, claim.entity());
		if (previous == null) return breach.revision() == -1 && !containsEntity(claim.entity());
		return breach.matches(previous) && (previous.revision() == claim.version()
				|| breach.revision() == -1 && previous.revision() == claim.version() + 1);
	}

	RoomOccupancy retireShell(UUID id, UUID specimen, WildClaims.Claim claim) {
		var account = accounts.get(id);
		if (account == null) return null;
		var previous = roomForEntity(id, specimen, claim.entity());
		var breach = account.incidents.escaped(claim.entity());
		boolean escaped = breach != null && breach.specimen().equals(specimen) && breach.species().equals(claim.species());
		if (previous != null) {
			// Older independent saves advanced the core revision at escape but left the entity one revision behind.
			boolean oldEscape = escaped && previous.core().position().equals(breach.core())
					&& previous.revision() == claim.version() + 1;
			if (previous.revision() != claim.version() && !oldEscape) return null;
			return releaseRoom(id, previous) ? previous : null;
		}
		if (claim.origin().isPresent()) {
			var link = claim.origin().get();
			if (account.rooms.containsKey(link.unit())) return null;
			var missing = new RoomOccupancy(link, specimen, claim.entity(), claim.version(), false);
			occupy(id, missing.release());
			return missing;
		}
		if (escaped) {
			account.incidents.retireUnloaded(claim.entity(), breach, claim.version());
			setDirty();
		}
		return null;
	}

	Intake intake(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		return account == null ? null : account.intake;
	}

	Intake issuer(UUID owner, UUID target, StationNode.Link destination, Intake.Egg egg) {
		var account = owned(owner, target);
		if (account == null || account.recovery.closed(destination.unit()) || egg.version() < 0 || egg.version() >= Long.MAX_VALUE - 1) return null;
		Account source = null;
		for (var candidate : accounts.values()) {
			var ticket = candidate.intake.egg(egg.specimen());
			if (ticket == null) continue;
			if (source != null || !ticket.equals(egg) || !owner.equals(candidate.supervisor) || candidate.recovery.pending(egg.specimen())) return null;
			source = candidate;
		}
		if (source == null || egg.origin().isPresent() != egg.unit().isPresent()) return null;
		if (egg.origin().isPresent()) {
			var origin = new StationNode.Link(egg.origin().get(), egg.unit().orElseThrow());
			if (!source.recovery.removed(origin) && (source != account || !origin.equals(destination))) return null;
		} else if (source != account && !source.intake.recovery(egg)) return null;
		return source.intake;
	}

	boolean extract(UUID owner, UUID id, List<Identifier> options, long cost) {
		var account = owned(owner, id);
		if (account == null || cost < 0 || account.settled < cost || !account.intake.offer(options, cost)) return false;
		account.settled -= cost;
		setDirty();
		return true;
	}

	boolean refundMissing(UUID owner, UUID id, List<Identifier> available) {
		var account = owned(owner, id);
		if (account == null || available.containsAll(account.intake.options())) return false;
		long refund = account.intake.paid();
		if (refund > Long.MAX_VALUE - account.pending - account.settled) return false;
		account.settled += refund;
		account.intake.clear();
		setDirty();
		return true;
	}

	List<Identifier> researchSpecies(UUID owner, UUID id) {
		var account = owned(owner, id);
		return account == null ? List.of() : List.copyOf(account.researchSpecies());
	}

	List<Identifier> blueprintSpecies(UUID owner, UUID id) {
		var account = owned(owner, id);
		return account == null ? List.of() : account.research.keySet().stream().sorted().toList();
	}

	Set<Identifier> archives(UUID owner, UUID id) {
		var account = owned(owner, id);
		if (account == null) return Set.of();
		var stages = new HashSet<Identifier>();
		account.research.values().forEach(research -> stages.addAll(research.stages));
		return Set.copyOf(stages);
	}

	Optional<Progress> progress(UUID supervisor, UUID id, Identifier species) {
		var account = owned(supervisor, id);
		if (account == null) return Optional.empty();
		var research = account.research(species);
		return Optional.of(new Progress(account.target > 0, account.target, account.pending, account.settled,
				research.points, research.stages));
	}

	boolean begin(UUID supervisor, UUID id, long target) {
		return begin(supervisor, id, target, 0);
	}

	boolean begin(UUID supervisor, UUID id, long target, long now) {
		return begin(supervisor, id, target, now, ContainmentConfig.meltdownInterval());
	}

	boolean begin(UUID supervisor, UUID id, long target, long now, int interval) {
		return begin(supervisor, id, target, now, interval, null);
	}

	boolean begin(UUID supervisor, UUID id, long target, long now, int interval, ServerLevel level) {
		var account = owned(supervisor, id);
		if (account == null || account.target != 0 || target <= 0 || target > Long.MAX_VALUE - account.settled) return false;
		if (account.shiftRevision < 0 || account.shiftRevision == Long.MAX_VALUE) return false;
		if (level != null && !account.cores.isEmpty() && hasCapacity(account, LegacyFacilities.read(level.getServer()))) {
			account.visit = FacilityVisit.offer(level, this, supervisor, id, account.shiftRevision + 1, List.copyOf(account.cores));
		}
		account.target = target;
		account.shiftRevision++;
		account.meltdownLevel = 0;
		account.ordealTriggered = false;
		account.nextMeltdown = now + interval;
		account.meltdowns.clear();
		setDirty();
		return true;
	}

	boolean active(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		return account != null && account.target > 0;
	}

	FacilityVisit visit(UUID owner, UUID id) {
		var account = owned(owner, id);
		return account == null || account.target == 0 ? null : account.visit;
	}

	boolean rejectVisit(UUID owner, UUID id, UUID expected) {
		var pending = visit(owner, id);
		if (pending == null || !pending.id().equals(expected)) return false;
		accounts.get(id).visit = null;
		setDirty();
		return true;
	}

	Intake.Egg approveVisit(ServerPlayer player, UUID id, FacilityVisit expected) {
		var owner = player.getUUID();
		var account = owned(owner, id);
		if (account == null || account.target == 0 || !expected.equals(account.visit)
				|| !hasCapacity(account, LegacyFacilities.read(player.level().getServer()))
				|| !expected.eligible(player.level(), this, owner)) return null;
		// 同一造访使用固定的标本身份，受损存档中的重复记录不能覆盖原凭据或已入室的标本。
		for (var other : accounts.values()) {
			if (other.intake.egg(expected.id()) != null || other != account && other.visit != null && other.visit.id().equals(expected.id())) return null;
			for (var room : other.rooms.values()) if (room.specimen().equals(expected.id())) return null;
		}
		var egg = new Intake.Egg(expected.species(), expected.id(), 1, false, Optional.empty(), Optional.empty());
		if (!expected.equals(account.visit) || !account.intake.admit(egg)) return null;
		account.visit = null;
		setDirty();
		return egg;
	}

	long shiftRevision(UUID id) { return accounts.get(id).shiftRevision; }
	IncidentBook incidents(UUID id) {
		var account = accounts.get(id);
		return account == null ? null : account.incidents;
	}

	void suppress(UUID facility, UUID entity, int reward) {
		var account = accounts.get(facility);
		if (account == null) return;
		if (account.incidents.suppress(entity)) {
			var previous = account.research(IncidentBook.APOCALYPSE);
			long points = Math.min(Long.MAX_VALUE - reward, previous.points) + reward;
			account.research.put(IncidentBook.APOCALYPSE, new Research(points, previous.stages, previous.blueprints, previous.observations));
		}
		setDirty();
	}

	void meltdown(UUID id, UUID unit, int penalty) {
		var account = accounts.get(id);
		if (account == null || account.meltdowns.remove(unit) == null) return;
		penalize(account, penalty);
	}

	void penalize(UUID id, int penalty) {
		var account = accounts.get(id);
		if (account != null && account.target > 0) penalize(account, penalty);
	}

	private void penalize(Account account, int penalty) {
		account.pending = Math.max(0, account.pending - penalty);
		setDirty();
	}

	boolean eligible(UUID owner, UUID id, int threshold) {
		var account = owned(owner, id);
		return account != null && account.target > 0 && !account.ordealTriggered && account.meltdownLevel >= threshold;
	}

	boolean markOrdeal(UUID owner, UUID id, long revision, int threshold) {
		if (!eligible(owner, id, threshold) || shiftRevision(id) != revision) return false;
		accounts.get(id).ordealTriggered = true;
		setDirty();
		return true;
	}

	long deadline(UUID id, UUID unit) {
		var account = accounts.get(id);
		return account == null || account.target == 0 ? 0 : account.meltdowns.getOrDefault(unit, 0L);
	}

	boolean schedule(UUID id, UUID unit, long now) {
		return schedule(id, unit, now, ContainmentConfig.meltdownInterval(), ContainmentConfig.meltdownDuration());
	}

	boolean schedule(UUID id, UUID unit, long now, int interval, int duration) {
		var account = accounts.get(id);
		if (account == null || account.target == 0 || account.nextMeltdown > now || account.meltdowns.containsKey(unit)) return false;
		boolean missingSchedule = account.nextMeltdown == 0;
		account.nextMeltdown = now + interval;
		setDirty();
		if (missingSchedule) return false;
		account.meltdowns.put(unit, now + duration);
		if (account.meltdownLevel < Integer.MAX_VALUE) account.meltdownLevel++;
		return true;
	}

	void clearDeadline(UUID id, UUID unit) {
		var account = accounts.get(id);
		if (account != null && account.meltdowns.remove(unit) != null) setDirty();
	}

	boolean rewind(UUID owner, UUID id, long now) {
		var account = owned(owner, id);
		if (account == null || account.target == 0 || !account.meltdowns.values().removeIf(deadline -> deadline > now)) return false;
		setDirty();
		return true;
	}

	boolean award(UUID supervisor, UUID id, Identifier species, WorkProgram program, int positive) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || !program.enabled() || positive < 0 || positive > program.boxes()) return false;
		var previous = account.research(species);
		long energy = (long) positive * program.energyPerBox();
		long points = (long) positive * program.pointsPerBox();
		if (points > Long.MAX_VALUE - previous.points || energy > Long.MAX_VALUE - account.pending - account.settled) return false;
		account.pending += energy;
		account.research.put(species, new Research(previous.points + points, previous.stages, previous.blueprints, previous.observations));
		setDirty();
		return true;
	}

	boolean observe(UUID supervisor, UUID id, Identifier species) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0) return false;
		var previous = account.research(species);
		if (previous.observations >= 2 || previous.points == Long.MAX_VALUE) return false;
		account.research.put(species, new Research(previous.points + 1, previous.stages, previous.blueprints, previous.observations + 1));
		setDirty();
		return true;
	}

	boolean convert(UUID supervisor, UUID id, int amount) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || amount <= 0 || amount > Long.MAX_VALUE - account.pending - account.settled) return false;
		account.pending += amount;
		setDirty();
		return true;
	}

	boolean settle(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || account.pending < account.target) return false;
		account.settled += account.pending;
		account.visit = null;
		account.meltdowns.clear();
		account.pending = 0;
		account.target = 0;
		setDirty();
		return true;
	}

	boolean terminate(UUID supervisor, UUID id, long penalty) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || penalty < 0) return false;
		account.settled -= Math.min(penalty, account.settled);
		account.visit = null;
		account.incidents.cancel();
		account.meltdowns.clear();
		account.pending = 0;
		account.target = 0;
		setDirty();
		return true;
	}

	boolean unlock(UUID supervisor, UUID id, Identifier species, WorkProgram program, Identifier requested) {
		return program.enabled() && unlock(supervisor, id, species, program.stages(), requested);
	}

	boolean unlock(UUID supervisor, UUID id, Identifier species, List<WorkProgram.Stage> stagesInOrder, Identifier requested) {
		var account = owned(supervisor, id);
		if (account == null || !account.research.containsKey(species) && !account.researchSpecies().contains(species)) return false;
		var previous = account.research(species);
		for (var stage : stagesInOrder) {
			if (previous.stages.contains(stage.id())) continue;
			if (!stage.id().equals(requested) || previous.points < stage.points()) return false;
			var stages = new HashSet<>(previous.stages);
			var blueprints = new HashSet<>(previous.blueprints);
			stages.add(stage.id());
			blueprints.addAll(stage.blueprints());
			account.research.put(species, new Research(previous.points - stage.points(), stages, blueprints, previous.observations));
			setDirty();
			return true;
		}
		return false;
	}

	boolean unlocked(UUID supervisor, UUID id, Identifier key, ResearchBlueprint recipe) {
		var account = owned(supervisor, id);
		if (account == null || !recipe.enabled()) return false;
		var research = account.research(recipe.species());
		return recipe.stage().map(research.stages::contains).orElseGet(() -> research.blueprints.contains(key));
	}

	static int trainingCost(double points) {
		return 1 + Math.max(0, (int) (points / 25));
	}

	boolean train(ServerPlayer player, UUID id, VirtueType type, double quotedPoints) {
		var account = owned(player.getUUID(), id);
		var attribute = player.getAttribute(type.attribute());
		if (account == null || attribute == null || !player.isAlive() || player.isSpectator()) return false;
		double points = attribute.getBaseValue();
		if (points != quotedPoints || !Double.isFinite(points) || points >= TRAINING_LIMIT) return false;
		int cost = trainingCost(points);
		if (account.settled < cost) return false;
		Virtues.setPoints(player, type, Math.min(TRAINING_LIMIT, points + 1));
		account.settled -= cost;
		setDirty();
		return true;
	}

	boolean spend(UUID supervisor, UUID id, Identifier key, ResearchBlueprint recipe) {
		if (!unlocked(supervisor, id, key, recipe)) return false;
		var account = accounts.get(id);
		if (account.settled < recipe.energy()) return false;
		account.settled -= recipe.energy();
		setDirty();
		return true;
	}
}
