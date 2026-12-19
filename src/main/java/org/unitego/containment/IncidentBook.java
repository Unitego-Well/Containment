package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.unitego.seedoflight.api.combat.CombatResources;
import org.unitego.seedoflight.api.combat.CombatShields;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;
import org.unitego.seedoflight.api.containment.WorkRisk.Channel;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class IncidentBook {
	static final int REVIVAL_TICKS = 200;
	static final Identifier DOCTOR = Identifier.parse("lobecorp:plague_doctor");
	static final Identifier WHITE_NIGHT = Identifier.parse("lobecorp:whitenight");
	static final Identifier APOCALYPSE = Identifier.parse("lobecorp:apocalypse_bird");
	static final Identifier SWAN = Identifier.parse("lobecorp:dream_of_a_black_swan");
	static final List<Identifier> BIRDS = List.of(Identifier.parse("lobecorp:punishing_bird"),
			Identifier.parse("lobecorp:big_bird"), Identifier.parse("lobecorp:judgement_bird"));

	record Breach(UUID specimen, Identifier species, GlobalPos core, long cooldown, long revision) {
		Breach(UUID specimen, Identifier species, GlobalPos core, long cooldown) {
			this(specimen, species, core, cooldown, -1);
		}
		static final Codec<Breach> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("specimen").forGetter(Breach::specimen), Identifier.CODEC.fieldOf("species").forGetter(Breach::species),
				GlobalPos.CODEC.fieldOf("core").forGetter(Breach::core), Codec.LONG.fieldOf("cooldown").forGetter(Breach::cooldown),
				Codec.LONG.optionalFieldOf("revision", -1L).forGetter(Breach::revision)
		).apply(fields, Breach::new));

		boolean matches(RoomOccupancy room) {
			return specimen.equals(room.specimen()) && core.equals(room.core().position()) && (revision == -1 || revision == room.revision());
		}

		Breach withCooldown(long deadline) { return new Breach(specimen, species, core, deadline, revision); }
	}

	private record Retired(UUID specimen, GlobalPos core, long revision) {
		static final Codec<Retired> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("specimen").forGetter(Retired::specimen),
				GlobalPos.CODEC.fieldOf("core").forGetter(Retired::core),
				Codec.LONG.fieldOf("revision").forGetter(Retired::revision)
		).apply(fields, Retired::new));
	}

	private static final Codec<Set<UUID>> WORKERS = UUIDUtil.CODEC.listOf(0, 256).xmap(HashSet::new, List::copyOf);
	static final Codec<IncidentBook> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Breach.CODEC).fieldOf("escaped").forGetter(book -> book.escaped),
			UUIDUtil.CODEC.listOf(0, 3).fieldOf("remaining").forGetter(book -> List.copyOf(book.remaining)),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, WORKERS).fieldOf("blessings").forGetter(book -> book.blessings),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Breach.CODEC).optionalFieldOf("recalls", Map.of()).forGetter(book -> book.recalls),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Retired.CODEC).optionalFieldOf("retired_rooms", Map.of()).forGetter(book -> book.retired)
	).apply(fields, IncidentBook::new));
	private final Map<UUID, Breach> escaped;
	private final Set<UUID> remaining;
	private final Map<UUID, Set<UUID>> blessings;
	private final Map<UUID, Breach> recalls;
	private final Map<UUID, Retired> retired;

	IncidentBook() { this(Map.of(), List.of(), Map.of(), Map.of(), Map.of()); }
	private IncidentBook(Map<UUID, Breach> escaped, List<UUID> remaining, Map<UUID, Set<UUID>> blessings, Map<UUID, Breach> recalls,
	                     Map<UUID, Retired> retired) {
		this.escaped = new HashMap<>(escaped);
		this.remaining = new HashSet<>(remaining);
		this.blessings = new HashMap<>(blessings);
		this.recalls = new HashMap<>(recalls);
		this.retired = new HashMap<>(retired);
	}

	static IncidentBook legacy(CompoundTag account) {
		var book = new IncidentBook();
		var specimens = account.getCompoundOrEmpty("specimens");
		for (var key : specimens.keySet()) {
			var subject = specimens.getCompoundOrEmpty(key);
			var behavior = subject.getCompoundOrEmpty("behavior");
			var id = UUID.fromString(key);
			behavior.read("blessed_workers", WORKERS).ifPresent(workers -> book.blessings.put(id, workers));
			if (!"BREACHED".equals(subject.getStringOr("state", ""))) continue;
			var entity = subject.read("entity", UUIDUtil.CODEC).orElse(null);
			var species = subject.read("definition", Identifier.CODEC).orElse(null);
			var pos = subject.read("unit", GlobalPos.CODEC).orElse(null);
			long revision = subject.getLongOr("claim_version", -1);
			if (entity != null && species != null && pos != null && revision >= 0) {
				book.escaped.put(entity, new Breach(id, species, pos, behavior.getLongOr("swan_cooldown_until", 0), revision));
			}
		}
		var event = account.getCompoundOrEmpty("three_birds");
		var selected = event.read("specimens", UUIDUtil.CODEC.listOf(3, 3)).orElse(List.of());
		if (new HashSet<>(selected).size() == 3) {
			book.remaining.addAll(selected);
			book.remaining.removeAll(event.read("suppressed", UUIDUtil.CODEC.listOf(0, 3)).orElse(List.of()));
		}
		return book;
	}

	Breach escaped(UUID entity) { return escaped.get(entity); }

	void retireUnloaded(UUID entity, Breach breach, long revision) {
		retired.put(entity, new Retired(breach.specimen(), breach.core(), revision));
	}

	boolean consumeRetirement(RoomOccupancy entry) {
		var ending = retired.get(entry.entity());
		if (ending == null || !ending.core().equals(entry.core().position()) || !ending.specimen().equals(entry.specimen())
				|| entry.revision() != ending.revision() && entry.revision() != ending.revision() + 1) return false;
		return retired.remove(entry.entity(), ending);
	}

	void breach(UUID entity, Breach entry) {
		recalls.remove(entity);
		escaped.put(entity, entry);
		if (!remaining.isEmpty() || !BIRDS.contains(entry.species)) return;
		var selected = new HashSet<UUID>();
		for (var bird : BIRDS) {
			var next = escaped.values().stream().filter(value -> value.species.equals(bird)
					&& value.core.dimension() == entry.core.dimension()).map(Breach::specimen).min(Comparator.comparing(UUID::toString));
			if (next.isEmpty()) return;
			selected.add(next.get());
		}
		if (selected.size() == 3) remaining.addAll(selected);
	}

	int remaining() { return remaining.size(); }
	void cancel() { remaining.clear(); }

	void recallAll(long deadline) {
		cancel();
		escaped.forEach((entity, record) -> recalls.put(entity, record.withCooldown(deadline)));
		escaped.clear();
	}

	void scheduleRevival(UUID entity, long deadline) {
		recalls.put(entity, escaped.get(entity).withCooldown(deadline));
	}

	Breach recall(UUID entity, GlobalPos core) {
		var entry = recalls.get(entity);
		return entry != null && entry.core.equals(core) ? entry : null;
	}

	void purgeLoaded(MinecraftServer server, UUID facility) {
		for (var id : List.copyOf(recalls.keySet())) {
			for (var level : server.getAllLevels()) {
				if (level.getEntity(id) instanceof LivingEntity subject && retired(subject, facility)) subject.discard();
			}
		}
	}

	boolean retired(LivingEntity entity, UUID facility) {
		var record = recalls.get(entity.getUUID());
		if (record == null || !SpecimenIdentity.matches(entity, record.species)) return false;
		var data = entity.getPersistentData();
		if (!data.contains("containment:issuer")) return record.revision >= 0 && CoreRecovery.legacy(data, record.specimen);
		return data.getBooleanOr("containment:breached", false)
				&& CoreRecovery.matchesLegacyMarker(data, record.specimen)
				&& data.read("containment:issuer", UUIDUtil.CODEC).filter(facility::equals).isPresent()
				&& data.read("containment:specimen", UUIDUtil.CODEC).filter(record.specimen::equals).isPresent()
				&& (record.revision == -1 || data.getLongOr("containment:version", -1) == record.revision);
	}

	static void join(EntityJoinLevelEvent event) {
		if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof LivingEntity subject)) return;
		var data = subject.getPersistentData();
		if (!data.contains("containment:issuer") && !data.contains(CoreRecovery.LEGACY_SPECIMEN)) return;
		var id = data.read("containment:issuer", UUIDUtil.CODEC).orElse(null);
		var ledger = FacilityLedger.get(level.getServer());
		if (ledger.retireOnJoin(id, subject)) event.setCanceled(true);
	}
	boolean suppress(UUID entity) {
		var previous = escaped.remove(entity);
		return previous != null && remaining.remove(previous.specimen) && remaining.isEmpty();
	}

	boolean bless(UUID id, UUID worker, int limit) {
		var workers = blessings.computeIfAbsent(id, ignored -> new HashSet<>());
		if (workers.size() < limit) workers.add(worker);
		return workers.size() >= limit;
	}
	void transformed(UUID specimen) { blessings.remove(specimen); }

	boolean retaliate(UUID entity, long now, int cooldown) {
		var record = escaped.get(entity);
		if (record == null || !SWAN.equals(record.species) || now < record.cooldown) return false;
		escaped.put(entity, record.withCooldown(now + cooldown));
		return true;
	}

	static void damage(LivingDamageEvent.Post event) {
		var subject = event.getEntity();
		if (event.getHealthDamage() <= 0 || !(subject.level() instanceof ServerLevel level)
				|| !subject.getPersistentData().getBooleanOr("containment:breached", false) || !SpecimenIdentity.matches(subject, SWAN)) return;
		var source = event.getSource();
		if (!(source.getEntity() instanceof LivingEntity attacker) || source.getDirectEntity() != attacker || !attacker.isAlive()
				|| attacker == subject || attacker.level() != level || source.is(DamageTypeTags.IS_PROJECTILE)
				|| !(source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO)
				|| source.is(DamageTypes.MACE_SMASH) || source.is(DamageTypes.SPEAR) || source.is(DamageTypes.STING))) return;
		var facility = subject.getPersistentData().read("containment:issuer", UUIDUtil.CODEC).orElse(null);
		if (facility == null) return;
		var server = level.getServer();
		var ledger = FacilityLedger.get(server);
		var rules = FacilitySettings.get(server).incidents();
		var book = ledger.incidents(facility);
		if (book == null || !book.retaliate(subject.getUUID(), server.overworld().getGameTime(), rules.swanCooldown())) return;
		ledger.setDirty();
		float overflow = CombatResources.resolve(attacker, subject, Map.of(Channel.SPIRIT, rules.swanDamage()));
		if (overflow > 0) CombatShields.hurtResolved(level, attacker, subject.damageSources().indirectMagic(subject, subject), overflow);
	}
}
