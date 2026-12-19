package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import org.unitego.seedoflight.api.containment.FacilityService;

import java.util.List;
import java.util.UUID;

record FacilityVisit(UUID id, UUID facility, long shift, StationNode.Link core, Identifier species) {
	private static final UUID NIL = new UUID(0, 0);
	static final Codec<FacilityVisit> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(FacilityVisit::id),
			UUIDUtil.CODEC.fieldOf("facility").forGetter(FacilityVisit::facility),
			Codec.LONG.fieldOf("shift").forGetter(FacilityVisit::shift),
			StationNode.Link.CODEC.fieldOf("core").forGetter(FacilityVisit::core),
			Identifier.CODEC.fieldOf("definition").forGetter(FacilityVisit::species)
	).apply(fields, FacilityVisit::new));

	boolean matches(UUID account, long revision) {
		return !NIL.equals(id) && !NIL.equals(core.unit()) && !NIL.equals(facility)
				&& facility.equals(account) && shift >= 0 && shift == revision;
	}

	static FacilityVisit offer(ServerLevel level, FacilityLedger ledger, UUID owner, UUID facility, long shift,
	                           List<StationNode.Link> cores) {
		var pool = SpecimenIntake.candidates(level.getServer());
		if (pool.isEmpty()) return null;
		for (var core : cores) {
			if (!vacant(level, ledger, owner, facility, core)) continue;
			var species = pool.get(level.getRandom().nextInt(pool.size()));
			return new FacilityVisit(UUID.randomUUID(), facility, shift, core, species);
		}
		return null;
	}

	boolean eligible(ServerLevel level, FacilityLedger ledger, UUID owner) {
		return SpecimenIntake.candidates(level.getServer()).contains(species) && vacant(level, ledger, owner, facility, core);
	}

	private static boolean vacant(ServerLevel level, FacilityLedger ledger, UUID owner, UUID facility, StationNode.Link link) {
		var node = link.resolve(level, owner);
		if (node == null || node.kind() != StationBlock.Kind.CORE || !facility.equals(node.facility()) || !node.vacant()) return false;
		if (!ledger.vacant(facility, link, node.version())) return false;
		var room = FacilityRoom.scan(level, node);
		// 危险级影响稳定度，旧版允许稳定和不稳定两种封闭房间。
		return room != null && !room.open() && room.loaded(level)
				&& SpecimenIntake.occupants(level, room, FacilityService.find(level.getServer()).orElseThrow()).isEmpty();
	}
}
