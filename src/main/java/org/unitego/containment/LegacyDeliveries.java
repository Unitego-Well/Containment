package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class LegacyDeliveries extends SavedData {
	record Pending(UUID facility, UUID owner, Identifier species, GlobalPos position, long version, boolean shell) {
		static final Codec<Pending> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("facility").forGetter(Pending::facility), UUIDUtil.CODEC.fieldOf("owner").forGetter(Pending::owner),
				Identifier.CODEC.fieldOf("species").forGetter(Pending::species), GlobalPos.CODEC.fieldOf("position").forGetter(Pending::position),
				Codec.LONG.fieldOf("version").forGetter(Pending::version), Codec.BOOL.fieldOf("shell").forGetter(Pending::shell)
		).apply(fields, Pending::new));

		UUID identity(UUID specimen) {
			var key = "containment:legacy/" + facility + "/" + specimen + "/" + version + "/" + shell;
			return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
		}

		boolean deliver(MinecraftServer server, UUID specimen) {
			var id = identity(specimen);
			var claim = shell ? WildClaims.get(server).find(specimen, server.overworld().getGameTime()) : null;
			if (shell && (claim == null || !claim.shell() || !id.equals(claim.entity()) || !facility.equals(claim.facility())
					|| !species.equals(claim.species()) || version != claim.version())) return true;
			var level = server.getLevel(position.dimension());
			if (level == null || !level.isLoaded(position.pos())) return false;
			var center = Vec3.atCenterOf(position.pos());
			Entity existing = null;
			for (var dimension : server.getAllLevels()) {
				var found = dimension.getEntity(id);
				if (found == null) continue;
				if (existing != null) return false;
				existing = found;
			}
			if (shell) {
				if (existing != null) return existing instanceof EggShell egg && egg.matches(specimen, claim);
				var entity = EggShell.TYPE.get().create(level, EntitySpawnReason.COMMAND);
				if (entity == null) return false;
				entity.setUUID(id);
				entity.setPos(center);
				entity.bind(specimen, claim);
				return level.addFreshEntity(entity);
			}
			var ledger = FacilityLedger.get(server);
			if (ledger.intake(owner, facility) == null) {
				var source = LegacyFacilities.read(server);
				if (source == null || !source.importAccount(server, facility, owner)) return false;
			}
			var intake = ledger.intake(owner, facility);
			var token = intake.egg(specimen);
			if (token == null || !token.specimen().equals(specimen) || token.version() != version || !token.species().equals(species)
					|| token.relocated() || token.unit().isPresent() || token.origin().isPresent()) return true;
			if (existing != null) return existing instanceof ItemEntity drop && drop.getItem().is(FacilityBlocks.EGG.get())
					&& token.equals(drop.getItem().get(FacilityBlocks.TOKEN.get()));
			var stack = new ItemStack(FacilityBlocks.EGG.get());
			stack.set(FacilityBlocks.TOKEN.get(), token);
			var drop = new ItemEntity(level, center.x, center.y, center.z, stack);
			drop.setUUID(id);
			if (!level.addFreshEntity(drop)) return false;
			if (!token.equals(intake.egg(specimen))) drop.discard();
			return true;
		}
	}

	private static final SavedDataType<LegacyDeliveries> TYPE = new SavedDataType<>(Identifier.parse("containment:legacy_deliveries"),
			() -> new LegacyDeliveries(Map.of()), Codec.unboundedMap(UUIDUtil.STRING_CODEC, Pending.CODEC)
			.xmap(LegacyDeliveries::new, queue -> queue.pending));
	private final Map<UUID, Pending> pending;

	private LegacyDeliveries(Map<UUID, Pending> entries) { pending = new HashMap<>(entries); }

	static void tick(MinecraftServer server) {
		var storage = server.overworld().getDataStorage();
		var queue = storage.get(TYPE);
		if (queue == null) {
			var legacy = LegacyFacilities.read(server);
			if (legacy == null) return;
			var entries = legacy.deliveries(WildClaims.get(server), server.overworld().getGameTime());
			queue = storage.computeIfAbsent(TYPE);
			queue.pending.putAll(entries);
			queue.setDirty();
		}
		if (!queue.pending.isEmpty() && queue.pending.entrySet().removeIf(entry -> entry.getValue().deliver(server, entry.getKey()))) {
			queue.setDirty();
		}
	}
}
