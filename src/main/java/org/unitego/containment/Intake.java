package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class Intake {
	record Egg(Identifier species, UUID specimen, long version, boolean relocated, Optional<GlobalPos> origin, Optional<UUID> unit) {
		static final Codec<Egg> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				Identifier.CODEC.fieldOf("definition").forGetter(Egg::species),
				UUIDUtil.CODEC.fieldOf("specimen_id").forGetter(Egg::specimen),
				Codec.LONG.fieldOf("claim_version").forGetter(Egg::version),
				Codec.BOOL.fieldOf("relocated").forGetter(Egg::relocated),
				GlobalPos.CODEC.optionalFieldOf("origin_core").forGetter(Egg::origin),
				UUIDUtil.CODEC.optionalFieldOf("origin_unit").forGetter(Egg::unit)
		).apply(fields, Egg::new));
	}
	static final Codec<Intake> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			Identifier.CODEC.listOf().fieldOf("choices").forGetter(Intake::options),
			Codec.LONG.fieldOf("paid").forGetter(Intake::paid),
			Codec.LONG.fieldOf("revision").forGetter(Intake::revision),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Egg.CODEC).fieldOf("eggs").forGetter(intake -> intake.eggs),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, CompoundTag.CODEC).optionalFieldOf("sealed", Map.of()).forGetter(intake -> intake.sealed),
			UUIDUtil.CODEC.listOf().optionalFieldOf("recoveries", List.of()).forGetter(intake -> List.copyOf(intake.recoveries)),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.LONG).optionalFieldOf("migration_deadlines", Map.of()).forGetter(intake -> intake.migrationDeadlines)
	).apply(fields, Intake::new));
	private List<Identifier> options;
	private long paid;
	private long revision;
	private final Map<UUID, Egg> eggs;
	private final Map<UUID, CompoundTag> sealed;
	private final Set<UUID> recoveries;
	private final Map<UUID, Long> migrationDeadlines;

	Intake() { this(List.of(), 0, 0, Map.of(), Map.of(), List.of(), Map.of()); }
	private Intake(List<Identifier> options, long paid, long revision, Map<UUID, Egg> eggs, Map<UUID, CompoundTag> sealed,
	               List<UUID> recoveries, Map<UUID, Long> migrationDeadlines) {
		if (paid < 0 || revision < 0 || options.size() > 3 || options.isEmpty() && paid != 0
				|| new HashSet<>(options).size() != options.size()) throw new IllegalArgumentException("Invalid extraction ledger");
		this.options = List.copyOf(options);
		this.paid = paid;
		this.revision = revision;
		this.eggs = new HashMap<>(eggs);
		this.sealed = new HashMap<>(sealed);
		this.recoveries = new HashSet<>(recoveries);
		this.recoveries.retainAll(eggs.keySet());
		this.migrationDeadlines = new HashMap<>(migrationDeadlines);
	}

	static Intake readLegacy(CompoundTag account) {
		var choices = account.read("extraction_choices", Identifier.CODEC.listOf()).orElse(List.of());
		var previous = new Intake(choices, account.getLongOr("extraction_paid_cost", 0), account.getLongOr("extraction_revision", 0),
				Map.of(), Map.of(), List.of(), Map.of());
		var subjects = account.getCompoundOrEmpty("specimens");
		for (var key : subjects.keySet()) {
			var data = subjects.getCompoundOrEmpty(key);
			var state = data.getStringOr("state", "");
			long deadline = data.getLongOr("migration_expire_game_time", 0);
			if (!state.equals("DORMANT_EGG")) {
				if (deadline > 0 && (state.equals("CONTAINED") || state.equals("REVIVING") || state.equals("BREACHED"))) {
					previous.migrationDeadlines.put(UUID.fromString(key), deadline);
				}
				continue;
			}
			var species = data.read("definition", Identifier.CODEC).orElse(null);
			long version = data.getLongOr("claim_version", -1);
			if (version < 0 || version >= Long.MAX_VALUE - 1 || species == null || data.contains("entity")
					|| data.getBooleanOr("pending_shell_spawn", false)) continue;
			var id = UUID.fromString(key);
			var origin = data.read("unit", GlobalPos.CODEC);
			var unit = data.read("unit_id", UUIDUtil.CODEC);
			if (data.contains("unit") != origin.isPresent() || data.contains("unit_id") != unit.isPresent()
					|| origin.isPresent() != unit.isPresent()) continue;
			boolean recovery = data.getBooleanOr("pending_recovery_drop", false);
			if (recovery && (unit.isPresent() || data.read("last_position", GlobalPos.CODEC).isEmpty())) continue;
			previous.eggs.put(id, new Egg(species, id, version, !recovery && deadline > 0, origin, unit));
			if (recovery) previous.recoveries.add(id);
			else if (deadline > 0) previous.migrationDeadlines.put(id, deadline);
		}
		return previous;
	}

	List<Identifier> options() { return options; }
	long paid() { return paid; }
	long revision() { return revision; }
	boolean offer(List<Identifier> choices, long cost) {
		if (!options.isEmpty() || cost < 0 || revision == Long.MAX_VALUE || choices.isEmpty() || choices.size() > 3
				|| choices.size() != new HashSet<>(choices).size()) return false;
		options = List.copyOf(choices);
		paid = cost;
		revision++;
		return true;
	}
	void clear() { options = List.of(); paid = 0; }
	Egg issue(Identifier species, long expected) {
		if (expected >= 0) {
			if (revision != expected || !options.contains(species)) return null;
			clear();
		}
		var egg = new Egg(species, UUID.randomUUID(), 1, false, Optional.empty(), Optional.empty());
		eggs.put(egg.specimen, egg);
		return egg;
	}
	boolean consume(Egg egg) { return eggs.remove(egg.specimen, egg); }
	Egg egg(UUID specimen) { return eggs.get(specimen); }
	void collectSpecies(Set<Identifier> species) { eggs.values().forEach(egg -> species.add(egg.species())); }
	boolean admit(Egg egg) { return eggs.putIfAbsent(egg.specimen, egg) == null; }
	void recover(Egg egg) {
		if (!admit(egg)) throw new IllegalStateException("Duplicate recovery ticket");
		recoveries.add(egg.specimen);
	}
	boolean recovery(Egg egg) { return !egg.relocated && egg.origin.isEmpty() && egg.unit.isEmpty() && recoveries.contains(egg.specimen); }
	void restore(Egg egg) { eggs.putIfAbsent(egg.specimen, egg); }
	long migrationDeadline(UUID specimen, long fallback) { return migrationDeadlines.getOrDefault(specimen, fallback); }
	Egg seal(Identifier species, UUID entity, long version, CompoundTag data, long deadline) {
		if (eggs.containsKey(entity) || version < 0 || version == Long.MAX_VALUE) return null;
		var egg = new Egg(species, entity, version + 1, true, Optional.empty(), Optional.empty());
		eggs.put(entity, egg);
		sealed.put(entity, data.copy());
		migrationDeadlines.put(entity, deadline);
		return egg;
	}
	CompoundTag snapshot(Egg egg) { return sealed.get(egg.specimen); }
	void finish(Egg egg) {
		sealed.remove(egg.specimen);
		migrationDeadlines.remove(egg.specimen);
		recoveries.remove(egg.specimen);
	}
}
