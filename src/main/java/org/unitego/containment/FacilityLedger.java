package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.unitego.seedoflight.api.containment.FacilityRules;
import org.unitego.seedoflight.api.containment.FacilityService.Progress;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
				OCCUPANCY.optionalFieldOf("rooms", Map.of()).forGetter(account -> account.rooms)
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
		long nextMeltdown;
		final Map<UUID, Long> meltdowns;
		final Intake intake;

		Account(UUID supervisor, long target, long pending, long settled, Map<Identifier, Research> research,
		        long nextMeltdown, Map<UUID, Long> meltdowns, Optional<Intake> intake, long revision, int meltdownLevel, boolean triggered,
		        Optional<IncidentBook> incidents, Map<UUID, RoomOccupancy> rooms) {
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
			this.meltdowns = new HashMap<>(meltdowns);
			this.intake = intake.orElseGet(Intake::new);
		}

		Research research(Identifier species) { return research.getOrDefault(species, Research.EMPTY); }
	}

	static final Codec<FacilityLedger> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Account.CODEC)
			.xmap(FacilityLedger::new, ledger -> ledger.accounts);
	private static final SavedDataType<FacilityLedger> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(Containment.ID, "facilities"), () -> new FacilityLedger(Map.of()), CODEC);
	private final Map<UUID, Account> accounts;

	private FacilityLedger(Map<UUID, Account> accounts) { this.accounts = new HashMap<>(accounts); }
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
		accounts.put(id, new Account(supervisor, target, pending, settled, entries, source.getLongOr("next_meltdown_game_time", 0),
				deadlines, Optional.of(intake), 0, Math.max(0, source.getIntOr("meltdown_level", 0)), source.getBooleanOr("ordeal_triggered", false),
				Optional.of(IncidentBook.legacy(source)), legacy.rooms(id, supervisor)));
		setDirty();
		return true;
	}

	UUID create(UUID supervisor) {
		UUID id = UUID.randomUUID();
		accounts.put(id, new Account(supervisor, 0, 0, 0, Map.of(), 0, Map.of(), Optional.empty(), 0, 0, false, Optional.empty(), Map.of()));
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
		var owner = account.supervisor;
		long local = 0;
		long supervised = 0;
		for (var other : accounts.values()) {
			for (var current : other.rooms.values()) {
				if (current.vacant()) continue;
				if (current.core().unit().equals(next.core().unit())) {
					if (account != other || !current.core().equals(next.core()) || !current.specimen().equals(next.specimen())
							|| next.revision() < current.revision()) return false;
					continue;
				}
				if (current.specimen().equals(next.specimen()) || current.entity().equals(next.entity())) return false;
				if (account == other) local++;
				if (owner.equals(other.supervisor)) supervised++;
			}
		}
		if (legacy != null) supervised += legacy.unloadedRooms(owner, accounts.keySet());
		var current = account.rooms.get(next.core().unit());
		if (current != null) {
			if (!current.vacant()) return true;
			if (!current.core().equals(next.core()) || current.revision() >= next.revision()) return false;
		}
		return !checkCapacity || local < ContainmentConfig.facilityCapacity() && supervised < ContainmentConfig.supervisorCapacity();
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
		return begin(supervisor, id, target, now, FacilityRules.DEFAULT);
	}

	boolean begin(UUID supervisor, UUID id, long target, long now, FacilityRules rules) {
		var account = owned(supervisor, id);
		if (account == null || account.target != 0 || target <= 0 || target > Long.MAX_VALUE - account.settled) return false;
		account.target = target;
		account.shiftRevision++;
		account.meltdownLevel = 0;
		account.ordealTriggered = false;
		account.nextMeltdown = now + rules.meltdownInterval();
		account.meltdowns.clear();
		setDirty();
		return true;
	}

	boolean active(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		return account != null && account.target > 0;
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
		return schedule(id, unit, now, FacilityRules.DEFAULT);
	}

	boolean schedule(UUID id, UUID unit, long now, FacilityRules rules) {
		var account = accounts.get(id);
		if (account == null || account.target == 0 || account.nextMeltdown > now || account.meltdowns.containsKey(unit)) return false;
		account.nextMeltdown = now + rules.meltdownInterval();
		account.meltdowns.put(unit, now + rules.meltdownDuration());
		if (account.meltdownLevel < Integer.MAX_VALUE) account.meltdownLevel++;
		setDirty();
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
		if (account == null) return false;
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
