package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.unitego.containment.StationNode.Link;

import java.util.UUID;

final class DoorAccess extends BlockEntity {
	private UUID owner;
	private UUID id = UUID.randomUUID();
	private Link core;
	private Link partner;

	DoorAccess(BlockPos pos, BlockState state) {
		super(FacilityBlocks.ACCESS.get(), pos, state);
	}

	void initialize(ServerPlayer actor) {
		owner = actor.getUUID();
		setChanged();
	}

	private Link link() { return new Link(GlobalPos.of(level.dimension(), worldPosition), id); }

	private DoorAccess resolve(Link target) {
		if (target == null || target.position().dimension() != level.dimension() || !level.isLoaded(target.position().pos())) return null;
		return level.getBlockEntity(target.position().pos()) instanceof DoorAccess access && !access.isRemoved()
				&& target.equals(access.link()) && owner != null && owner.equals(access.owner) ? access : null;
	}

	BlockPos paired() {
		var other = resolve(partner);
		return other != null && link().equals(other.partner) ? other.worldPosition : null;
	}

	boolean canOpen(ServerLevel world) {
		if (partner == null) return true;
		var pos = paired();
		if (pos == null) return false;
		var state = world.getBlockState(pos);
		return state.getBlock() instanceof AirlockBlock gate && !gate.isOpen(state) && gate.complete(world, pos, state);
	}

	boolean permits(ServerPlayer actor) {
		if (core == null) return true;
		var facing = getBlockState().getValue(DoorBlock.FACING);
		if (ObservationWindow.allows(actor.position(), worldPosition, facing)) return true;
		var node = core.resolve(actor.level(), owner);
		if (node == null || !owner.equals(actor.getUUID())) return false;
		if (node.claim() == null) return true;
		var server = actor.level().getServer();
		return WorkPrograms.current(server).queue.status(owner, node.facility(), core.unit())
				.filter(work -> actor.getUUID().equals(work.worker())).isPresent()
				|| ToolPrograms.current(server).get(node.claim().species()) != null;
	}

	boolean permits(Employee employee) {
		if (core == null) return true;
		var node = core.resolve((ServerLevel) level, owner);
		return node != null && employee.serves(owner, node.facility());
	}

	boolean select(ServerPlayer actor, ItemStack stack) {
		if (level != actor.level() || actor.isSpectator() || !actor.isAlive() || owner != null && !actor.getUUID().equals(owner)
				|| !worldPosition.closerToCenterThan(actor.position(), 8) || getBlockState().getValue(DoorBlock.OPEN)) return false;
		if (owner == null) initialize(actor);
		var source = stack.remove(FacilityBlocks.LINK.get());
		if (source == null) {
			stack.set(FacilityBlocks.LINK.get(), link());
			return true;
		}
		if (source.equals(link())) {
			var other = resolve(partner);
			if (other != null && source.equals(other.partner)) {
				other.partner = null;
				other.setChanged();
			}
			partner = null;
			core = null;
		} else {
			if (source.position().pos().distSqr(worldPosition) > 32 * 32 || partner != null) return false;
			var node = source.resolve(actor.level(), owner);
			if (node != null && node.kind() == StationBlock.Kind.CORE) {
				core = source;
			} else {
				var other = resolve(source);
				if (other == null || other.partner != null || other.getBlockState().getValue(DoorBlock.OPEN)
						|| core == null || !core.equals(other.core) || core.resolve(actor.level(), owner) == null) return false;
				partner = source;
				other.partner = link();
				other.setChanged();
			}
		}
		setChanged();
		return true;
	}

	@Override protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		owner = input.read("owner", UUIDUtil.CODEC).orElse(null);
		id = input.read("door", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		core = input.read("core", Link.CODEC).orElse(null);
		partner = input.read("partner", Link.CODEC).orElse(null);
		if (owner == null) core = null;
	}

	@Override protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.storeNullable("owner", UUIDUtil.CODEC, owner);
		output.store("door", UUIDUtil.CODEC, id);
		output.storeNullable("core", Link.CODEC, core);
		output.storeNullable("partner", Link.CODEC, partner);
	}
}
