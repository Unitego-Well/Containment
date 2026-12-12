package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.unitego.seedoflight.api.containment.FacilityService.Progress;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkProgram;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class FacilityLedger extends SavedData {
	private static final Codec<Set<Identifier>> IDS = Identifier.CODEC.listOf().xmap(Set::copyOf, List::copyOf);
	private record Research(long points, Set<Identifier> stages, Set<Identifier> blueprints) {
		static final Research EMPTY = new Research(0, Set.of(), Set.of());
		static final Codec<Research> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				Codec.LONG.fieldOf("points").forGetter(Research::points),
				IDS.fieldOf("archive_stages").forGetter(Research::stages),
				IDS.fieldOf("blueprints").forGetter(Research::blueprints)
		).apply(fields, Research::new));

		Research {
			if (points < 0) throw new IllegalArgumentException("Negative research balance");
			stages = Set.copyOf(stages);
			blueprints = Set.copyOf(blueprints);
		}
	}

	private static final class Account {
		static final Codec<Account> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("supervisor").forGetter(account -> account.supervisor),
				Codec.LONG.fieldOf("target").forGetter(account -> account.target),
				Codec.LONG.fieldOf("pending_energy").forGetter(account -> account.pending),
				Codec.LONG.fieldOf("settled_energy").forGetter(account -> account.settled),
				Codec.unboundedMap(Identifier.CODEC, Research.CODEC).fieldOf("research").forGetter(account -> account.research)
		).apply(fields, Account::new));

		final UUID supervisor;
		final Map<Identifier, Research> research;
		long target;
		long pending;
		long settled;
		long shiftRevision;

		Account(UUID supervisor, long target, long pending, long settled, Map<Identifier, Research> research) {
			if (target < 0 || pending < 0 || settled < 0 || pending > Long.MAX_VALUE - settled || target == 0 && pending != 0) {
				throw new IllegalArgumentException("Invalid facility balances");
			}
			this.supervisor = supervisor;
			this.target = target;
			this.pending = pending;
			this.settled = settled;
			this.research = new HashMap<>(research);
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

	UUID create(UUID supervisor) {
		UUID id = UUID.randomUUID();
		accounts.put(id, new Account(supervisor, 0, 0, 0, Map.of()));
		setDirty();
		return id;
	}

	private Account owned(UUID supervisor, UUID id) {
		var account = accounts.get(id);
		return account != null && account.supervisor.equals(supervisor) ? account : null;
	}

	Optional<Progress> progress(UUID supervisor, UUID id, Identifier species) {
		var account = owned(supervisor, id);
		if (account == null) return Optional.empty();
		var research = account.research(species);
		return Optional.of(new Progress(account.target > 0, account.target, account.pending, account.settled,
				research.points, research.stages));
	}

	boolean begin(UUID supervisor, UUID id, long target) {
		var account = owned(supervisor, id);
		if (account == null || account.target != 0 || target <= 0 || target > Long.MAX_VALUE - account.settled) return false;
		account.target = target;
		account.shiftRevision++;
		setDirty();
		return true;
	}

	boolean active(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		return account != null && account.target > 0;
	}

	long shiftRevision(UUID id) { return accounts.get(id).shiftRevision; }

	boolean award(UUID supervisor, UUID id, Identifier species, WorkProgram program, int positive) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || !program.enabled() || positive < 0 || positive > program.boxes()) return false;
		var previous = account.research(species);
		long energy = (long) positive * program.energyPerBox();
		long points = (long) positive * program.pointsPerBox();
		if (points > Long.MAX_VALUE - previous.points || energy > Long.MAX_VALUE - account.pending - account.settled) return false;
		account.pending += energy;
		account.research.put(species, new Research(previous.points + points, previous.stages, previous.blueprints));
		setDirty();
		return true;
	}

	boolean settle(UUID supervisor, UUID id) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || account.pending < account.target) return false;
		account.settled += account.pending;
		account.pending = 0;
		account.target = 0;
		setDirty();
		return true;
	}

	boolean terminate(UUID supervisor, UUID id, long penalty) {
		var account = owned(supervisor, id);
		if (account == null || account.target == 0 || penalty < 0) return false;
		account.settled -= Math.min(penalty, account.settled);
		account.pending = 0;
		account.target = 0;
		setDirty();
		return true;
	}

	boolean unlock(UUID supervisor, UUID id, Identifier species, WorkProgram program, Identifier requested) {
		var account = owned(supervisor, id);
		if (account == null || !program.enabled()) return false;
		var previous = account.research(species);
		for (var stage : program.stages()) {
			if (previous.stages.contains(stage.id())) continue;
			if (!stage.id().equals(requested) || previous.points < stage.points()) return false;
			var stages = new HashSet<>(previous.stages);
			var blueprints = new HashSet<>(previous.blueprints);
			stages.add(stage.id());
			blueprints.addAll(stage.blueprints());
			account.research.put(species, new Research(previous.points - stage.points(), stages, blueprints));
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

	boolean spend(UUID supervisor, UUID id, Identifier key, ResearchBlueprint recipe) {
		if (!unlocked(supervisor, id, key, recipe)) return false;
		var account = accounts.get(id);
		if (account.settled < recipe.energy()) return false;
		account.settled -= recipe.energy();
		setDirty();
		return true;
	}
}
