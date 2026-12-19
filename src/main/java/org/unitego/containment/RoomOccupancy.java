package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;

import java.util.UUID;

/// A vacant revision keeps an unloaded core from reclaiming a specimen after it died elsewhere.
record RoomOccupancy(StationNode.Link core, UUID specimen, UUID entity, long revision, boolean vacant) {
	static final Codec<RoomOccupancy> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			StationNode.Link.CODEC.fieldOf("core").forGetter(RoomOccupancy::core),
			UUIDUtil.CODEC.fieldOf("specimen").forGetter(RoomOccupancy::specimen),
			UUIDUtil.CODEC.fieldOf("entity").forGetter(RoomOccupancy::entity),
			Codec.LONG.fieldOf("revision").forGetter(RoomOccupancy::revision),
			Codec.BOOL.optionalFieldOf("vacant", false).forGetter(RoomOccupancy::vacant)
	).apply(fields, RoomOccupancy::new));

	RoomOccupancy {
		if (revision < 0) throw new IllegalArgumentException("Negative room revision");
	}

	RoomOccupancy release() { return new RoomOccupancy(core, specimen, entity, revision, true); }

	RoomOccupancy reviving() { return new RoomOccupancy(core, specimen, specimen, revision + 1, false); }
}
