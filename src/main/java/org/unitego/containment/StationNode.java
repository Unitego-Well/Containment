package org.unitego.containment;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class StationNode extends BlockEntity {
	record Link(GlobalPos position, UUID unit) {
		private static final UUID UNVERIFIED = new UUID(0, 0);
		private static final Codec<Link> CURRENT = RecordCodecBuilder.create(fields -> fields.group(
				GlobalPos.CODEC.fieldOf("position").forGetter(Link::position),
				UUIDUtil.CODEC.optionalFieldOf("unit", UNVERIFIED).forGetter(Link::unit)
		).apply(fields, Link::new));
		static final Codec<Link> CODEC = Codec.either(CURRENT, GlobalPos.CODEC).xmap(
				value -> value.map(link -> link, pos -> new Link(pos, UNVERIFIED)), Either::left);

		StationNode resolve(ServerLevel level, UUID owner) {
			if (unit.equals(UNVERIFIED) || level.dimension() != position.dimension() || !level.isLoaded(position.pos())) return null;
			return level.getBlockEntity(position.pos()) instanceof StationNode node && !node.isRemoved()
					&& unit.equals(node.unit) && owner.equals(node.owner) ? node : null;
		}
	}

	record Claim(UUID entity, Identifier species) {
		static final Codec<Claim> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("entity").forGetter(Claim::entity),
				Identifier.CODEC.fieldOf("species").forGetter(Claim::species)
		).apply(fields, Claim::new));

		boolean matches(LivingEntity subject) {
			return entity.equals(subject.getUUID()) && SpecimenIdentity.matches(subject, species);
		}

		LivingEntity live(ServerLevel level) {
			return level.getEntity(entity) instanceof LivingEntity subject && subject.isAlive() && matches(subject) ? subject : null;
		}

		LivingEntity inRoom(ServerLevel level, FacilityRoom room) {
			var subject = live(level);
			return subject != null && room.inside(subject.blockPosition()) ? subject : null;
		}

		boolean present(ServerLevel level, FacilityRoom room) { return inRoom(level, room) != null; }
	}

	private UUID owner;
	private UUID unit = UUID.randomUUID();
	private UUID facility;
	private Link destination;
	private Claim claim;
	private int counter = -1;
	private long suppressionUntil;
	private boolean alarm;
	private UUID legacyFacility;
	private UUID legacySpecimen;
	private UUID legacyBinding;
	private List<BlockPos> legacyDoors = List.of();
	private boolean restoreFixtures;
	private LegacyFixtures fixtures;
	private UUID breached;
	private UUID specimenId;
	private LegacyFacilities.Recovery recovery;
	private long version;

	StationNode(BlockPos pos, BlockState state) {
		super(state.is(FacilityBlocks.CORE.get()) ? FacilityBlocks.CORE_ENTITY.get() : FacilityBlocks.STATION_ENTITY.get(), pos, state);
	}

	void initialize(ServerPlayer player) {
		owner = player.getUUID();
		setChanged();
	}

	@Override public void onLoad() {
		super.onLoad();
		if (!(level instanceof ServerLevel world)) return;
		if (legacyFacility != null || legacyBinding != null) importLegacy(world);
		if (kind() == StationBlock.Kind.CORE && facility != null && owner != null) {
			FacilityLedger.get(world.getServer()).rememberCore(owner, facility, link());
			reconcile(world);
		}
	}

	private void importLegacy(ServerLevel world) {
		var source = LegacyFacilities.read(world.getServer());
		if (source == null) return;
		var position = GlobalPos.of(world.dimension(), worldPosition);
		if (kind() == StationBlock.Kind.CORE && legacyFacility != null) {
			var previous = source.core(world.getServer(), legacyFacility, unit, position, legacySpecimen).orElse(null);
			if (previous == null) return;
			facility = legacyFacility;
			owner = previous.owner();
			claim = previous.claim();
			counter = previous.counter();
			version = previous.revision();
			suppressionUntil = previous.cooldown();
			breached = previous.breached();
			specimenId = legacySpecimen;
			recovery = previous.recovery();
			alarm = breached != null;
			restoreFixtures = true;
			legacyFacility = null;
			legacySpecimen = null;
			legacyDoors = List.of();
			setChanged();
		} else if (legacyBinding != null && owner != null) {
			source.station(owner, legacyBinding, position, kind() == StationBlock.Kind.TERMINAL).ifPresent(link -> {
				destination = link;
				legacyBinding = null;
				setChanged();
			});
		}
	}

	RoomOccupancy occupancy() {
		if (version < 0 || unit.equals(Link.UNVERIFIED)) return null;
		UUID entity;
		if (claim != null) entity = claim.entity();
		else if (breached != null) entity = breached;
		else if (recovery != null && !recovery.relocating()) entity = recovery.entity().orElse(recovery.specimen());
		else return null;
		var species = claim != null ? claim.species() : recovery == null ? null : recovery.species();
		return new RoomOccupancy(link(), specimenId == null ? entity : specimenId, entity, version, false,
				Optional.ofNullable(species));
	}

	private void reconcile(ServerLevel world) {
		var entry = occupancy();
		if (entry == null) return;
		var ledger = FacilityLedger.get(world.getServer());
		if (ledger.intake(owner, facility) == null) return;
		if (ledger.removed(facility, link())) {
			clearOccupant();
			return;
		}
		var known = ledger.occupancy(facility, unit);
		if (known == null || known.core().equals(entry.core()) && known.revision() < entry.revision()) {
			if (breached != null && ledger.incidents(facility).consumeRetirement(entry)) {
				ledger.occupy(facility, entry.release());
				clearOccupant();
			} else if (!ledger.restoreRoom(owner, facility, entry)) {
				clearOccupant();
			}
		} else if (!known.matches(entry) && !applyRecall(ledger)) {

			clearOccupant();
		} else if (!known.equals(entry)) {
			ledger.occupy(facility, entry);
		}
	}

	private void clearOccupant() {
		claim = null;
		breached = null;
		specimenId = null;
		recovery = null;
		alarm = false;
		version++;
		setChanged();
	}

	StationBlock.Kind kind() { return ((StationBlock) getBlockState().getBlock()).kind; }
	Link link() { return new Link(GlobalPos.of(level.dimension(), worldPosition), unit); }
	UUID facility() { return facility; }
	UUID owner() { return owner; }
	Claim claim() { return claim; }
	boolean recovering() { return recovery != null; }
	boolean vacant() {
		return claim == null && breached == null && recovery == null && specimenId == null
				&& version >= 0 && version < Long.MAX_VALUE - 1 && !unit.equals(Link.UNVERIFIED);
	}
	int counter() { return counter; }
	long version() { return version; }

	boolean accessible(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && player.level() == level && player.getUUID().equals(owner)
				&& worldPosition.closerToCenterThan(player.position(), 8) && link().resolve(player.level(), owner) == this;
	}

	StationNode core(ServerPlayer player) {
		if (!accessible(player)) return null;
		if (kind() == StationBlock.Kind.CORE) return this;
		if (destination == null || worldPosition.distSqr(destination.position.pos()) > 32 * 32) return null;
		var core = destination.resolve(player.level(), owner);
		return core != null && core.kind() == StationBlock.Kind.CORE ? core : null;
	}

	void ensureFacility(ServerPlayer player, FacilityService service) {
		if (facility == null) {
			facility = service.create(player);
			FacilityLedger.get(player.level().getServer()).rememberCore(owner, facility, link());
			setChanged();
		}
	}

	void link(ServerPlayer actor, ItemStack stack) {
		if (!accessible(actor)) {
			StationDialogs.notify(actor, "denied");
			return;
		}
		var selected = stack.remove(FacilityBlocks.LINK.get());
		if (selected == null && kind() == StationBlock.Kind.CORE) {
			stack.set(FacilityBlocks.LINK.get(), link());
			StationDialogs.notify(actor, "selected");
			return;
		}
		var source = selected == null ? null : selected.resolve(actor.level(), owner);
		if (source == null || source == this || source.kind() != StationBlock.Kind.CORE
				|| worldPosition.distSqr(source.worldPosition) > 32 * 32 || facility != null) {
			StationDialogs.notify(actor, "unlinked");
			return;
		}
		if (kind() == StationBlock.Kind.CORE) {
			source.ensureFacility(actor, FacilityService.find(actor.level().getServer()).orElseThrow());
			facility = source.facility;
			FacilityLedger.get(actor.level().getServer()).rememberCore(owner, facility, link());
		} else {
			destination = selected;
			legacyBinding = null;
		}
		version++;
		setChanged();
		StationDialogs.notify(actor, "linked");
	}

	boolean register(ServerLevel level, FacilityService service) {
		if (claim != null || recovering()) return false;
		var room = FacilityRoom.scan(level, this);
		if (room == null || room.open()) return false;
		var candidates = level.getEntitiesOfClass(LivingEntity.class, room.bounds(), entity ->
				!(entity instanceof Player || entity instanceof Employee) && entity.isAlive() && room.inside(entity.blockPosition())
						&& SpecimenIntake.supported(service, entity).isPresent());
		if (candidates.size() != 1) return false;
		return assign(candidates.getFirst(), service, 0);
	}

	boolean assign(LivingEntity specimen, FacilityService service, long previous) {
		if (claim != null || recovering() || !specimen.isAlive() || previous < 0
				|| version < 0 || unit.equals(Link.UNVERIFIED)) return false;
		var species = SpecimenIntake.supported(service, specimen).orElse(null);
		if (species == null) return false;
		long last = Math.max(version, Math.max(previous, specimen.getPersistentData().getLongOr("containment:version", 0)));
		if (last >= Long.MAX_VALUE - 1) return false;
		if (!(level instanceof ServerLevel world) || facility == null || owner == null) return false;
		var server = world.getServer();
		var ledger = FacilityLedger.get(server);
		var tag = specimen.getPersistentData();
		var identity = SpecimenIntake.specimenId(specimen);
		if (identity == null) return false;
		var next = new RoomOccupancy(link(), identity, specimen.getUUID(), last + 1, false, Optional.of(species));

		if (breached != null && !breached.equals(specimen.getUUID())) return false;
		if (!ledger.canAdmit(owner, facility, next, LegacyFacilities.read(server))) return false;
		var breach = ledger.incidents(facility).escaped(specimen.getUUID());
		if (breach != null && (!species.equals(breach.species()) || !identity.equals(breach.specimen()))) return false;
		if (tag.getBooleanOr("containment:breached", false) && (breach == null
				|| tag.read("containment:issuer", UUIDUtil.CODEC).filter(facility::equals).isEmpty())) return false;
		if (!WildClaims.releaseForCapture(world, specimen, facility)) return false;
		ledger.occupy(facility, next);
		specimenId = identity;
		if (breach != null) ledger.suppress(facility, specimen.getUUID(), FacilitySettings.get(server).incidents().birdResearch());
		else if (tag.getBooleanOr("containment:breached", false)) {
			var issuer = tag.read("containment:issuer", UUIDUtil.CODEC).orElse(null);
			if (issuer != null) FacilityLedger.get(world.getServer()).suppress(issuer, specimen.getUUID(), FacilitySettings.get(world.getServer()).incidents().birdResearch());
		}
		claim = new Claim(specimen.getUUID(), species);

		specimen.getPersistentData().remove("containment:breached");
		specimen.getPersistentData().store("containment:core", Link.CODEC, link());
		tag.store("containment:specimen", UUIDUtil.CODEC, specimenId);
		if (facility != null) specimen.getPersistentData().store("containment:issuer", UUIDUtil.CODEC, facility);
		else specimen.getPersistentData().remove("containment:issuer");
		var risk = service.program(claim.species()).map(program -> program.risk()).orElse(WorkRisk.NONE);
		counter = risk.counter();
		alarm = false;
		breached = null;
		if (counter > 0) counter = Math.clamp(specimen.getPersistentData().getIntOr("containment:counter", counter), 1, counter);
		version = last + 1;
		specimen.getPersistentData().putLong("containment:version", version);
		setChanged();
		NeoForge.EVENT_BUS.post(new WorkIncidentEvent(specimen, false));
		return true;
	}

	boolean decreaseCounter(LivingEntity specimen, WorkRisk risk, FacilityRoom room) {
		return decreaseCounter(specimen, risk, room, false);
	}

	private boolean decreaseCounter(LivingEntity specimen, WorkRisk risk, FacilityRoom room, boolean meltdown) {
		if (!(level instanceof ServerLevel world) || risk.counter() == 0 || claim == null || !claim.matches(specimen)) return false;
		if (world.getGameTime() >= suppressionUntil && room.poweredSuppressor(world)) {
			suppressionUntil = world.getGameTime() + FacilitySettings.get(world.getServer()).suppressorCooldown();
			setChanged();
			return false;
		}
		counter = (counter <= 0 ? risk.counter() : Math.min(counter, risk.counter())) - 1;
		if (counter > 0) specimen.getPersistentData().putInt("containment:counter", counter);
		else {
			specimen.getPersistentData().remove("containment:counter");
			counter = risk.counter();
			if (risk.escapable()) {
				alarm = true;
				breached = specimen.getUUID();
				var ledger = FacilityLedger.get(world.getServer());
				var book = ledger.incidents(facility);
				if (book != null) {
					book.breach(breached, new IncidentBook.Breach(specimenId == null ? breached : specimenId, claim.species, link().position(), 0, version + 1));
					ledger.setDirty();
				}
				specimen.getPersistentData().putBoolean("containment:breached", true);
				specimen.getPersistentData().remove("containment:core");
				claim = null;
				version++;
				ledger.occupy(facility, occupancy());
				specimen.getPersistentData().putLong("containment:version", version);
			} else if (!meltdown) {
				var server = world.getServer();
				FacilityLedger.get(server).penalize(facility, FacilitySettings.get(server).incidents().meltdownPenalty());
			}
		}
		setChanged();
		return claim == null;
	}

	void bless(ServerLevel world, LivingEntity subject, UUID worker) {
		if (claim == null || !IncidentBook.DOCTOR.equals(claim.species) || !claim.matches(subject) || version >= Long.MAX_VALUE - 1) return;
		var server = world.getServer();
		var ledger = FacilityLedger.get(server);
		var book = ledger.incidents(facility);
		if (book == null) return;
		if (specimenId == null) specimenId = claim.entity;
		var rules = FacilitySettings.get(server).incidents();
		boolean transform = book.bless(specimenId, worker, rules.blessingLimit());
		ledger.setDirty();
		if (!transform) return;
		var program = WorkPrograms.current(server).get(IncidentBook.WHITE_NIGHT);
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(IncidentBook.WHITE_NIGHT).orElse(null);
		if (type == null || program == null || !(type.create(world, EntitySpawnReason.COMMAND) instanceof LivingEntity replacement)) return;
		replacement.absSnapTo(subject.getX(), subject.getY(), subject.getZ(), subject.getYRot(), subject.getXRot());
		var data = replacement.getPersistentData();
		data.store("containment:core", Link.CODEC, link());
		data.store("containment:issuer", UUIDUtil.CODEC, facility);
		data.store("containment:specimen", UUIDUtil.CODEC, specimenId);
		data.putLong("containment:version", version + 1);
		if (!world.addFreshEntity(replacement)) return;
		claim = new Claim(replacement.getUUID(), IncidentBook.WHITE_NIGHT);
		version++;
		ledger.occupy(facility, occupancy());
		counter = program.risk().counter();
		book.transformed(specimenId);
		subject.discard();
		setChanged();
	}

	void retire(RoomOccupancy previous) {
		if (!(level instanceof ServerLevel world) || !previous.equals(occupancy())) return;
		WorkPrograms.current(world.getServer()).queue.cancel(owner, facility, unit);
		clearOccupant();
	}

	boolean release(ServerPlayer player, FacilityService service) {
		if (claim == null || breached != null || recovering() || !player.getUUID().equals(owner) || level != player.level()) return false;
		var ledger = FacilityLedger.get(player.level().getServer());
		var previous = occupancy();
		if (previous == null || !ledger.release(player.level(), owner, facility, previous, claim.species())) return false;
		ledger.clearDeadline(facility, unit);
		service.cancel(player, facility, unit);
		clearOccupant();
		return true;
	}

	void restoreAlarm(StationNode node) {
		if (kind() != StationBlock.Kind.ALARM || destination != null || owner != null && !owner.equals(node.owner)) return;
		owner = node.owner;
		destination = node.link();
		legacyBinding = null;
		setChanged();
	}

	void tickAlarm() {
		if (destination == null || owner == null || !(level instanceof ServerLevel world) || world.getServer().getTickCount() % 20 != 0) return;
		var node = destination.resolve(world, owner);
		boolean lit = node != null && (node.alarm || FacilityLedger.get(world.getServer()).deadline(node.facility, node.unit) > 0);
		if (getBlockState().getValue(AlarmBlock.LIT) != lit) {
			world.setBlock(worldPosition, getBlockState().setValue(AlarmBlock.LIT, lit), Block.UPDATE_ALL);
		}
	}

	boolean applyRecall(FacilityLedger ledger) {
		if (breached == null || claim != null || recovery != null || ledger.intake(owner, facility) == null) return false;
		var book = ledger.incidents(facility);
		var recall = book.recall(breached, link().position());
		var current = occupancy();
		if (recall == null || current == null || !recall.matches(current)) return false;
		var known = ledger.occupancy(facility, unit);
		// Suppression advances the room immediately, even when the core itself is unloaded.
		if (!current.equals(known) && (version >= Long.MAX_VALUE - 2 || !current.reviving().equals(known))) return false;
		version = known.revision();
		recovery = new LegacyFacilities.Recovery(recall.specimen(), recall.species(), Optional.empty(), recall.cooldown());
		breached = null;
		ledger.occupy(facility, occupancy());
		alarm = false;
		setChanged();
		return true;
	}

	void tickCore() {
		if (facility == null || owner == null || version < 0 || unit.equals(Link.UNVERIFIED)
				|| !(level instanceof ServerLevel world) || world.getServer().getTickCount() % 20 != 0) return;
		var server = world.getServer();
		if (breached != null) applyRecall(FacilityLedger.get(server));
		if (restoreFixtures) {
			if (fixtures == null) {
				var source = LegacyFacilities.read(server);
				if (source != null) fixtures = source.fixtures(link(), facility);
			}
			if (fixtures != null && fixtures.apply(world, this, breached)) {
				restoreFixtures = false;
				fixtures = null;
				setChanged();
			}
		}
		if (recovery != null && server.overworld().getGameTime() >= recovery.deadline()) {
			var pending = recovery;
			recovery = null;
			try {
				SpecimenIntake.recover(world, this, pending);
			} finally {
				if (claim == null) recovery = pending;
			}
		}
		if (claim == null) return;
		var living = claim.live(world);
		if (living != null && !living.getPersistentData().contains("containment:issuer")) {
			var tag = living.getPersistentData();
			var identity = specimenId == null ? claim.entity : specimenId;
			if (tag.getBooleanOr("containment:breached", false)
					|| tag.contains("containment:core") && tag.read("containment:core", Link.CODEC).filter(link()::equals).isEmpty()
					|| tag.contains("containment:specimen") && tag.read("containment:specimen", UUIDUtil.CODEC).filter(identity::equals).isEmpty()
					|| !CoreRecovery.matchesLegacyMarker(tag, identity)
					|| tag.contains("containment:version") && tag.getLongOr("containment:version", -1) != version) return;
			tag.store("containment:core", Link.CODEC, link());
			tag.store("containment:issuer", UUIDUtil.CODEC, facility);
			tag.store("containment:specimen", UUIDUtil.CODEC, identity);
			tag.putLong("containment:version", version);
		}
		var ledger = FacilityLedger.get(server);
		if (!ledger.active(owner, facility)) return;
		Challenges.ordeal(world, this, ledger);
		var programs = WorkPrograms.current(server);
		var program = programs.get(claim.species);
		if (program == null || program.risk().counter() == 0 || living == null) return;
		var job = programs.queue.status(owner, facility, unit);
		if (job.isPresent() && !job.get().paused()) return;
		long now = server.overworld().getGameTime();
		long deadline = ledger.deadline(facility, unit);
		if (deadline == 0) {
			var rules = FacilitySettings.get(server);
			int duration = rules.meltdownDuration();
			if (ledger.schedule(facility, unit, now, rules.meltdownInterval(), duration)) {
				var player = server.getPlayerList().getPlayer(owner);
				if (player != null) player.sendSystemMessage(StationDialogs.text("meltdown", claim.species.toString(), (duration + 19L) / 20));
			}
		} else if (deadline <= now) {
			var room = FacilityRoom.scan(world, this);
			if (room == null || !claim.present(world, room)) return;
			ledger.meltdown(facility, unit, FacilitySettings.get(server).incidents().meltdownPenalty());
			if (decreaseCounter(living, program.risk(), room, true)) {
				programs.queue.cancel(owner, facility, unit);
				StationWork.breach(world, room.nearestDoor(living.position()), living, owner);
			}
		}
	}

	@Override
	public void preRemoveSideEffects(BlockPos position, BlockState state) {
		super.preRemoveSideEffects(position, state);
		if (facility == null || owner == null || !(level instanceof ServerLevel world) || kind() != StationBlock.Kind.CORE
				|| !worldPosition.equals(position) || version < 0 || unit.equals(Link.UNVERIFIED)) return;
		if (claim != null && (breached != null || recovering()) || recovering() && (breached != null
				|| !recovery.specimen().equals(specimenId))) return;
		var server = world.getServer();
		var ledger = FacilityLedger.get(server);
		if (breached != null) applyRecall(ledger);
		var previous = occupancy();
		var species = claim != null ? claim.species() : recovery == null ? null : recovery.species();
		boolean hasEntity = claim != null || recovery != null && recovery.entity().isPresent();
		if (previous != null && specimenId == null) return;
		if (!ledger.removeCore(world, owner, facility, link(), previous, species, hasEntity)) return;
		WorkPrograms.current(server).queue.cancel(owner, facility, unit);
		if (previous != null) clearOccupant();
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (legacyFacility != null) {
			output.store("facility_id", UUIDUtil.CODEC, legacyFacility);
			output.store("unit_id", UUIDUtil.CODEC, unit);
			output.storeNullable("specimen_id", UUIDUtil.CODEC, legacySpecimen);
			output.store("doors", BlockPos.CODEC.listOf(), legacyDoors);
			return;
		}
		output.storeNullable("binding", UUIDUtil.CODEC, legacyBinding);
		output.storeNullable("supervisor", UUIDUtil.CODEC, owner);
		output.store("unit", UUIDUtil.CODEC, unit);
		output.storeNullable("account", UUIDUtil.CODEC, facility);
		output.storeNullable("destination", Link.CODEC, destination);
		output.storeNullable("specimen", Claim.CODEC, claim);
		output.putInt("counter", counter);
		output.putLong("suppression_until", suppressionUntil);
		output.putBoolean("alarm", alarm);
		output.putBoolean("restore_fixtures", restoreFixtures);
		output.storeNullable("breached", UUIDUtil.CODEC, breached);
		output.storeNullable("identity", UUIDUtil.CODEC, specimenId);
		output.storeNullable("recovery", LegacyFacilities.Recovery.CODEC, recovery);
		output.putLong("revision", version);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		owner = input.read("supervisor", UUIDUtil.CODEC).or(() -> input.read("owner", UUIDUtil.CODEC)).orElse(null);
		facility = input.read("account", UUIDUtil.CODEC).orElse(null);
		unit = input.read("unit", UUIDUtil.CODEC).or(() -> input.read("unit_id", UUIDUtil.CODEC))
				.orElseGet(() -> facility == null ? UUID.randomUUID() : Link.UNVERIFIED);
		destination = input.read("destination", Link.CODEC).orElse(null);
		legacyFacility = facility == null ? input.read("facility_id", UUIDUtil.CODEC).orElse(null) : null;
		legacySpecimen = input.read("specimen_id", UUIDUtil.CODEC).orElse(null);
		legacyDoors = input.read("doors", BlockPos.CODEC.listOf()).orElse(List.of());
		legacyBinding = destination == null ? input.read("binding", UUIDUtil.CODEC).orElse(null) : null;
		claim = input.read("specimen", Claim.CODEC).orElse(null);
		counter = input.getIntOr("counter", -1);
		suppressionUntil = input.getLongOr("suppression_until", 0);
		alarm = input.getBooleanOr("alarm", false);
		restoreFixtures = input.getBooleanOr("restore_fixtures", false);
		breached = input.read("breached", UUIDUtil.CODEC).orElse(null);
		specimenId = input.read("identity", UUIDUtil.CODEC).orElse(null);
		recovery = input.read("recovery", LegacyFacilities.Recovery.CODEC).orElse(null);
		version = input.getLongOr("revision", facility != null && (claim != null || breached != null || recovering()) ? -1 : 0);
	}
}
