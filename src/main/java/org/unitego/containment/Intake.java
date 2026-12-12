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
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Egg.CODEC).fieldOf("eggs").forGetter(intake -> intake.eggs)
	).apply(fields, Intake::new));
	private List<Identifier> options;
	private long paid;
	private long revision;
	private final Map<UUID, Egg> eggs;

	Intake() { this(List.of(), 0, 0, Map.of()); }
	private Intake(List<Identifier> options, long paid, long revision, Map<UUID, Egg> eggs) {
		if (paid < 0 || revision < 0 || options.size() > 3 || options.isEmpty() && paid != 0
				|| new HashSet<>(options).size() != options.size()) throw new IllegalArgumentException("Invalid extraction ledger");
		this.options = List.copyOf(options);
		this.paid = paid;
		this.revision = revision;
		this.eggs = new HashMap<>(eggs);
	}

	static Intake readLegacy(CompoundTag account) {
		var choices = account.read("extraction_choices", Identifier.CODEC.listOf()).orElse(List.of());
		var previous = new Intake(choices, account.getLongOr("extraction_paid_cost", 0), account.getLongOr("extraction_revision", 0), Map.of());
		var subjects = account.getCompoundOrEmpty("specimens");
		for (var key : subjects.keySet()) {
			var data = subjects.getCompoundOrEmpty(key);
			if (!data.getStringOr("state", "").equals("DORMANT_EGG")) continue;
			var species = data.read("definition", Identifier.CODEC).orElse(null);
			long version = data.getLongOr("claim_version", -1);
			if (version < 0 || species == null) continue;
			var id = UUID.fromString(key);
			previous.eggs.put(id, new Egg(species, id, version, false, Optional.empty(), Optional.empty()));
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
	void restore(Egg egg) { eggs.putIfAbsent(egg.specimen, egg); }
}
