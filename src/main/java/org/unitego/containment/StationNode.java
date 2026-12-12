package org.unitego.containment;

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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.unitego.seedoflight.api.containment.FacilityService;

import java.util.UUID;

final class StationNode extends BlockEntity {
	record Link(GlobalPos position, UUID unit) {
		static final Codec<Link> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				GlobalPos.CODEC.fieldOf("position").forGetter(Link::position),
				UUIDUtil.CODEC.fieldOf("unit").forGetter(Link::unit)
		).apply(fields, Link::new));

		StationNode resolve(ServerLevel level, UUID owner) {
			if (level.dimension() != position.dimension() || !level.isLoaded(position.pos())) return null;
			return level.getBlockEntity(position.pos()) instanceof StationNode node && !node.isRemoved()
					&& unit.equals(node.unit) && owner.equals(node.owner) ? node : null;
		}
	}

	record Claim(UUID entity, Identifier species) {
		static final Codec<Claim> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				UUIDUtil.CODEC.fieldOf("entity").forGetter(Claim::entity),
				Identifier.CODEC.fieldOf("species").forGetter(Claim::species)
		).apply(fields, Claim::new));

		boolean present(ServerLevel level, FacilityRoom room) {
			return level.getEntity(entity) instanceof LivingEntity specimen && specimen.isAlive()
					&& species.equals(BuiltInRegistries.ENTITY_TYPE.getKey(specimen.getType()))
					&& room.inside(specimen.blockPosition());
		}
	}

	private UUID owner;
	private UUID unit = UUID.randomUUID();
	private UUID facility;
	private Link destination;
	private Claim claim;
	private long version;

	StationNode(BlockPos pos, BlockState state) {
		super(state.is(FacilityBlocks.CORE.get()) ? FacilityBlocks.CORE_ENTITY.get() : FacilityBlocks.STATION_ENTITY.get(), pos, state);
	}

	void initialize(ServerPlayer player) {
		owner = player.getUUID();
		setChanged();
	}

	StationBlock.Kind kind() { return ((StationBlock) getBlockState().getBlock()).kind; }
	Link link() { return new Link(GlobalPos.of(level.dimension(), worldPosition), unit); }
	UUID facility() { return facility; }
	UUID owner() { return owner; }
	Claim claim() { return claim; }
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
		} else {
			destination = selected;
		}
		version++;
		setChanged();
		StationDialogs.notify(actor, "linked");
	}

	boolean register(ServerLevel level, FacilityService service) {
		if (claim != null) return false;
		var room = FacilityRoom.scan(level, this);
		if (room == null || room.open()) return false;
		var candidates = level.getEntitiesOfClass(LivingEntity.class, room.bounds(), entity ->
				!(entity instanceof Player || entity instanceof Employee) && entity.isAlive() && room.inside(entity.blockPosition())
						&& service.program(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())).isPresent());
		if (candidates.size() != 1) return false;
		var specimen = candidates.getFirst();
		claim = new Claim(specimen.getUUID(), BuiltInRegistries.ENTITY_TYPE.getKey(specimen.getType()));
		version++;
		setChanged();
		return true;
	}

	boolean release(ServerPlayer player, FacilityService service) {
		if (claim == null) return false;
		service.cancel(player, facility, unit);
		claim = null;
		version++;
		setChanged();
		return true;
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.storeNullable("supervisor", UUIDUtil.CODEC, owner);
		output.store("unit", UUIDUtil.CODEC, unit);
		output.storeNullable("account", UUIDUtil.CODEC, facility);
		output.storeNullable("destination", Link.CODEC, destination);
		output.storeNullable("specimen", Claim.CODEC, claim);
		output.putLong("revision", version);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		owner = input.read("supervisor", UUIDUtil.CODEC).orElse(null);
		unit = input.read("unit", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		facility = input.read("account", UUIDUtil.CODEC).orElse(null);
		destination = input.read("destination", Link.CODEC).orElse(null);
		claim = input.read("specimen", Claim.CODEC).orElse(null);
		version = input.getLongOr("revision", 0);
	}
}
