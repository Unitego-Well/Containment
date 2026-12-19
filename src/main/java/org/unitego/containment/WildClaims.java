package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import org.unitego.seedoflight.api.combat.Remains;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class WildClaims extends SavedData {
	private static final String SUPPRESSED = "containment:suppressed";

	record Region(ResourceKey<Level> dimension, int gridX, int gridZ, Identifier species) {
		static final Codec<Region> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(Region::dimension),
				Codec.INT.fieldOf("region_x").forGetter(Region::gridX), Codec.INT.fieldOf("region_z").forGetter(Region::gridZ),
				Identifier.CODEC.fieldOf("definition").forGetter(Region::species)
		).apply(fields, Region::new));

		static Region at(GlobalPos pos, Identifier species) {
			int width = ContainmentConfig.regionWidth();
			return new Region(pos.dimension(), Math.floorDiv(pos.pos().getX(), width), Math.floorDiv(pos.pos().getZ(), width), species);
		}
	}

	record Claim(UUID facility, Identifier species, UUID entity, long version, boolean shell, long expires,
	             Optional<Region> region, Optional<StationNode.Link> origin) {
		static final Codec<Claim> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("facility").forGetter(Claim::facility), Identifier.CODEC.fieldOf("definition").forGetter(Claim::species),
				UUIDUtil.CODEC.fieldOf("entity").forGetter(Claim::entity), Codec.LONG.fieldOf("claim_version").forGetter(Claim::version),
				Codec.BOOL.fieldOf("shell").forGetter(Claim::shell), Codec.LONG.fieldOf("expiry").forGetter(Claim::expires),
				Region.CODEC.optionalFieldOf("region").forGetter(Claim::region), StationNode.Link.CODEC.optionalFieldOf("origin").forGetter(Claim::origin)
		).apply(fields, Claim::new));

		boolean expired(long now) { return expires > 0 && now >= expires; }
	}

	static final SavedDataType<WildClaims> TYPE = new SavedDataType<>(Identifier.parse("containment:specimen_claims"),
			() -> new WildClaims(Map.of()), Codec.unboundedMap(UUIDUtil.STRING_CODEC, Claim.CODEC).xmap(WildClaims::new, ledger -> ledger.claims));
	private final Map<UUID, Claim> claims = new HashMap<>();
	private final Map<Region, UUID> regions = new HashMap<>();
	private final Map<UUID, UUID> entities = new HashMap<>();

	WildClaims(Map<UUID, Claim> saved) { saved.forEach(this::insert); }

	static WildClaims get(MinecraftServer server) {
		var storage = server.overworld().getDataStorage();
		var saved = storage.get(TYPE);
		if (saved != null) return saved;
		var created = storage.computeIfAbsent(TYPE);
		var legacy = LegacyFacilities.read(server);
		if (legacy != null) legacy.importWild(created);
		created.setDirty();
		return created;
	}

	boolean insert(UUID specimen, Claim claim) {
		if (claims.containsKey(specimen) || entities.containsKey(claim.entity) || claim.version < 0 || claim.version >= Long.MAX_VALUE - 1
				|| claim.expires < 0 || claim.region.filter(region -> !region.species.equals(claim.species) || regions.containsKey(region)).isPresent()) return false;
		claims.put(specimen, claim);
		entities.put(claim.entity, specimen);
		claim.region.ifPresent(region -> regions.put(region, specimen));
		return true;
	}

	Claim find(UUID id, long now) {
		var claim = claims.get(id);
		if (claim == null || !claim.expired(now)) return claim;
		remove(id, claim);
		return null;
	}

	boolean remove(UUID id, Claim expected) {
		if (!claims.remove(id, expected)) return false;
		entities.remove(expected.entity, id);
		expected.region.ifPresent(region -> regions.remove(region, id));
		setDirty();
		return true;
	}

	public static boolean reserve(ServerPlayer owner, UUID facility, LivingEntity subject) {
		var level = owner.level();
		var server = level.getServer();
		if (!Containment.STANDALONE || !server.isSameThread() || !owner.isAlive() || owner.isSpectator()
				|| server.getPlayerList().getPlayer(owner.getUUID()) != owner || !subject.isAlive() || subject.level() != level
				|| level.getEntity(subject.getUUID()) != subject || subject.getPersistentData().contains("containment:core")
				|| subject.getPersistentData().contains("containment:issuer") || subject.getPersistentData().getBooleanOr("containment:breached", false)
				|| FacilityLedger.get(server).intake(owner.getUUID(), facility) == null || FacilityLedger.get(server).containsEntity(subject.getUUID())) return false;
		var service = FacilityService.find(server).orElseThrow();
		var type = SpecimenIntake.supported(service, subject).orElse(null);
		if (type == null) return false;
		var data = subject.getPersistentData();
		var specimen = data.contains(CoreRecovery.LEGACY_SPECIMEN) || data.contains("containment:specimen")
				? SpecimenIntake.specimenId(subject) : UUID.randomUUID();
		if (specimen == null) return false;
		var region = Region.at(GlobalPos.of(level.dimension(), subject.blockPosition()), type);
		var state = get(server);
		var previous = state.regions.get(region);
		if (previous != null && state.find(previous, server.overworld().getGameTime()) != null) return false;
		if (!state.insert(specimen, new Claim(facility, type, subject.getUUID(), 1, false, 0, Optional.of(region), Optional.empty()))) return false;
		state.setDirty();
		return true;
	}

	static boolean releaseForCapture(ServerLevel level, LivingEntity subject, UUID facility) {
		var state = get(level.getServer());
		var id = state.entities.get(subject.getUUID());
		if (id == null) return true;
		var claim = state.claims.get(id);
		return !claim.shell && claim.facility.equals(facility) && SpecimenIdentity.matches(subject, claim.species)
				&& CoreRecovery.matchesLegacyMarker(subject.getPersistentData(), id) && state.remove(id, claim);
	}

	static void removed(EntityLeaveLevelEvent event) {
		if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof LivingEntity subject)
				|| subject.getRemovalReason() != Entity.RemovalReason.KILLED) return;
		if (subject.getPersistentData().getBooleanOr(SUPPRESSED, false)) return;
		if (!confirmDeath(level, subject) && subject instanceof Mob mob && mob.getEncodeId() != null) {
			var remains = Remains.capture(level, mob);
			if (mob instanceof Sweeper sweeper && sweeper.challenge() != null) remains.expireAt(level.getGameTime() + 200);
			level.addFreshEntity(remains);
		}
	}

	private record Death(UUID specimen, Claim claim, boolean wild) {
		boolean breached() { return !wild && claim.origin.isEmpty(); }
	}

	private Death resolveDeath(MinecraftServer server, LivingEntity subject, FacilityLedger ledger) {
		var entity = subject.getUUID();
		var tag = subject.getPersistentData();
		var registered = entities.get(entity);
		var type = SpecimenIdentity.resolve(subject).orElse(null);
		if (type == null) return null;
		if (registered != null) {
			var wild = claims.get(registered);
			if (tag.contains("containment:issuer") || wild == null || wild.shell || !wild.species.equals(type)
					|| !CoreRecovery.matchesLegacyMarker(tag, registered) || wild.version >= Long.MAX_VALUE - 2) return null;
			return new Death(registered, wild, true);
		}
		UUID specimen;
		Claim claim;
		if (tag.contains("containment:issuer")) {
			var account = tag.read("containment:issuer", UUIDUtil.CODEC).orElse(null);
			var origin = tag.read("containment:core", StationNode.Link.CODEC);
			specimen = tag.read("containment:specimen", UUIDUtil.CODEC).orElse(null);
			if (account == null || specimen == null || tag.contains("containment:core") != origin.isPresent()
					|| origin.isPresent() == tag.getBooleanOr("containment:breached", false)) return null;
			if (!CoreRecovery.matchesLegacyMarker(tag, specimen)) return null;
			if (origin.isPresent()) {
				var link = origin.get();
				var world = server.getLevel(link.position().dimension());
				if (world != null && world.isLoaded(link.position().pos())
						&& world.getBlockEntity(link.position().pos()) instanceof StationNode node
						&& node.link().equals(link) && (node.claim() == null || !node.claim().matches(subject))) return null;
			}
			claim = new Claim(account, type, entity, tag.getLongOr("containment:version", -1), false, 0, Optional.empty(), origin);
		} else {
			specimen = tag.read(CoreRecovery.LEGACY_SPECIMEN, UUIDUtil.CODEC).orElse(null);
			if (specimen == null || !CoreRecovery.legacy(tag, specimen)) return null;
			claim = ledger.legacyBreach(specimen, entity, type);
		}
		if (claim == null || !claim.species.equals(type) || claim.version >= Long.MAX_VALUE - 2 || claims.containsKey(specimen)
				|| !ledger.canShell(specimen, claim)) return null;
		return new Death(specimen, claim, false);
	}

	static boolean canReward(ServerLevel level, LivingEntity subject) {
		var server = level.getServer();
		var death = get(server).resolveDeath(server, subject, FacilityLedger.get(server));
		return death != null && death.breached();
	}

	private static boolean confirmDeath(ServerLevel level, LivingEntity subject) {
		var server = level.getServer();
		var tag = subject.getPersistentData();
		boolean managed = tag.contains("containment:issuer") || tag.contains(CoreRecovery.LEGACY_SPECIMEN);
		var state = server.overworld().getDataStorage().get(TYPE);
		if (state == null) {
			if (!managed && LegacyFacilities.read(server) == null) return false;
			state = get(server);
		}
		if (!managed && !state.entities.containsKey(subject.getUUID())) return false;
		var ledger = FacilityLedger.get(server);
		var death = state.resolveDeath(server, subject, ledger);
		if (death == null) return false;
		boolean recalled = death.breached() && ContainmentConfig.autoRecontain()
				&& ledger.recallBreached(level, death.specimen, death.claim, GlobalPos.of(level.dimension(), subject.blockPosition()));
		if (!recalled && !state.shell(level, subject, ledger, death)) return false;
		tag.putBoolean(SUPPRESSED, true);
		if (death.breached()) SpecimenIntake.rewardSuppression(level, subject);
		return true;
	}

	private boolean shell(ServerLevel level, LivingEntity subject, FacilityLedger ledger, Death death) {
		var server = level.getServer();
		var specimen = death.specimen;
		var claim = death.claim;
		var shell = EggShell.TYPE.get().create(level, EntitySpawnReason.COMMAND);
		if (shell == null) return false;
		long expiry = claim.region.isPresent() ? ContainmentConfig.shellExpiry(server.overworld().getGameTime()) : 0;
		var next = new Claim(claim.facility, claim.species, shell.getUUID(), claim.version + 1, true, expiry, claim.region, claim.origin);
		shell.bind(specimen, next);
		shell.setPos(subject.position());
		if (!level.addFreshEntity(shell)) return false;
		if (!SpecimenIdentity.matches(subject, claim.species) || !CoreRecovery.matchesLegacyMarker(subject.getPersistentData(), specimen)
				|| (death.wild ? !remove(specimen, claim) : !ledger.canShell(specimen, claim))) {
			shell.discard();
			return false;
		}
		if (!insert(specimen, next)) {
			shell.discard();
			if (death.wild) insert(specimen, claim);
			return false;
		}
		setDirty();
		var previous = ledger.retireShell(claim.facility, specimen, claim);
		ledger.suppress(claim.facility, claim.entity, FacilitySettings.get(server).incidents().birdResearch());
		if (previous != null) {
			var link = previous.core();
			ledger.clearDeadline(claim.facility, link.unit());
			var origin = server.getLevel(link.position().dimension());
			if (origin != null && origin.isLoaded(link.position().pos())
					&& origin.getBlockEntity(link.position().pos()) instanceof StationNode node
					&& claim.facility.equals(node.facility())) node.retire(previous);
		}
		return true;
	}
}
