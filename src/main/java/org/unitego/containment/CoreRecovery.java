package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// The issuing account saves departures and pending drops together with its room revisions.
final class CoreRecovery {
	static final String LEGACY_SPECIMEN = "lobecorp_containment_live_specimen";
	static final Codec<CoreRecovery> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, GlobalPos.CODEC).fieldOf("removed").forGetter(state -> state.removed),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Departure.CODEC).fieldOf("departures").forGetter(state -> state.departures),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, LegacyDeliveries.Pending.CODEC).fieldOf("pending").forGetter(state -> state.pending)
	).apply(fields, CoreRecovery::new));

	private final Map<UUID, GlobalPos> removed;
	private final Map<UUID, Departure> departures;
	private final Map<UUID, LegacyDeliveries.Pending> pending;
	private boolean delivering;

	CoreRecovery() { this(Map.of(), Map.of(), Map.of()); }

	private CoreRecovery(Map<UUID, GlobalPos> removed, Map<UUID, Departure> departures, Map<UUID, LegacyDeliveries.Pending> pending) {
		this.removed = new HashMap<>(removed);
		this.departures = new HashMap<>(departures);
		this.pending = new HashMap<>(pending);
	}

	boolean removed(StationNode.Link link) { return link.position().equals(removed.get(link.unit())); }
	boolean closed(UUID unit) { return removed.containsKey(unit); }
	void close(StationNode.Link link) { removed.put(link.unit(), link.position()); }
	boolean pending(UUID specimen) { return pending.containsKey(specimen); }

	static boolean legacy(CompoundTag data, UUID specimen) {
		return data.read(LEGACY_SPECIMEN, UUIDUtil.CODEC).filter(specimen::equals).isPresent()
				&& !data.contains("containment:issuer") && !data.contains("containment:core")
				&& !data.contains("containment:specimen") && !data.contains("containment:version");
	}

	static boolean matchesLegacyMarker(CompoundTag data, UUID specimen) {
		return !data.contains(LEGACY_SPECIMEN) || data.read(LEGACY_SPECIMEN, UUIDUtil.CODEC).filter(specimen::equals).isPresent();
	}

	void queue(UUID facility, UUID owner, GlobalPos position, Intake.Egg egg) {
		pending.put(egg.specimen(), new LegacyDeliveries.Pending(facility, owner, egg.species(), position, egg.version(), false));
	}

	void deliver(MinecraftServer server, UUID facility, UUID owner, FacilityLedger ledger) {
		if (delivering || pending.isEmpty()) return;
		delivering = true;
		try {
			for (var specimen : List.copyOf(pending.keySet())) {
				var drop = pending.get(specimen);
				if (drop.shell() || !facility.equals(drop.facility()) || !owner.equals(drop.owner())) continue;
				if (drop.deliver(server, specimen) && pending.remove(specimen, drop)) ledger.setDirty();
			}
		} finally {
			delivering = false;
		}
	}

	record Departure(RoomOccupancy room, Identifier species, boolean discard) {
		static final Codec<Departure> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				RoomOccupancy.CODEC.fieldOf("room").forGetter(Departure::room),
				Identifier.CODEC.fieldOf("species").forGetter(Departure::species),
				Codec.BOOL.fieldOf("discard").forGetter(Departure::discard)
		).apply(fields, Departure::new));

		boolean matches(UUID facility, LivingEntity subject) {
			if (room.vacant() || !room.entity().equals(subject.getUUID()) || !SpecimenIdentity.matches(subject, species)) return false;
			var data = subject.getPersistentData();
			if (data.getBooleanOr("containment:breached", false)) return false;
			if (!matchesLegacyMarker(data, room.specimen())) return false;
			if (!data.contains("containment:issuer")) return legacy(data, room.specimen());
			return data.read("containment:issuer", UUIDUtil.CODEC).filter(facility::equals).isPresent()
					&& data.read("containment:core", StationNode.Link.CODEC).filter(room.core()::equals).isPresent()
					&& data.read("containment:specimen", UUIDUtil.CODEC).filter(room.specimen()::equals).isPresent()
					&& data.getLongOr("containment:version", -1) == room.revision();
		}

		void unbind(LivingEntity subject) {
			var data = subject.getPersistentData();
			data.remove("containment:core");
			data.remove("containment:issuer");
			data.remove(LEGACY_SPECIMEN);
			data.store("containment:specimen", UUIDUtil.CODEC, room.specimen());
			data.putLong("containment:version", room.revision());
		}
	}

	boolean depart(ServerLevel world, UUID facility, Departure departure, Runnable commit) {
		var id = departure.room().entity();
		if (departures.containsKey(id)) return false;
		var found = world.getEntity(id);
		for (var other : world.getServer().getAllLevels()) {
			if (other == world) continue;
			var candidate = other.getEntity(id);
			if (candidate == null) continue;
			if (found != null) return false;
			found = candidate;
		}
		if (found == null) {
			departures.put(id, departure);
			commit.run();
		} else {
			if (!(found instanceof LivingEntity subject) || !departure.matches(facility, subject)) return false;
			commit.run();
			if (departure.discard()) subject.discard();
			else departure.unbind(subject);
		}
		return true;
	}

	Departure take(UUID facility, LivingEntity subject) {
		var departure = departures.get(subject.getUUID());
		if (departure == null || !departure.matches(facility, subject)) return null;
		return departures.remove(subject.getUUID());
	}
}
