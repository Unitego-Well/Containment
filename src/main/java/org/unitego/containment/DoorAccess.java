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

import java.util.List;
import java.util.UUID;

final class DoorAccess extends BlockEntity {
	private UUID owner;
	private UUID id = UUID.randomUUID();
	private Link core;
	private Link partner;
	private boolean frameBound;
	private int damage;
	private UUID attacker;

	void restore(StationNode node, UUID doorId, Link other, int previousDamage, UUID subject) {
		if (owner != null || core != null || partner != null) return;
		id = doorId;
		owner = node.owner();
		core = node.link();
		partner = other;
		damage = Math.min(previousDamage, durability());
		if (subject != null) breach(subject);
		setChanged();
	}

	int damage() { return damage; }

	private int durability() {
		var state = getBlockState();
		return state.is(FacilityBlocks.ENERGY.get()) ? 500 : state.is(FacilityBlocks.BLAST.get()) ? 250 : 100;
	}

	boolean breach(UUID subject) {
		if (core == null || owner == null || !(level instanceof ServerLevel world)) return false;
		attacker = subject;
		world.scheduleTick(worldPosition, getBlockState().getBlock(), 20);
		setChanged();
		return true;
	}

	boolean underAttack(ServerLevel world, AirlockBlock gate, BlockState state) {
		if (attacker == null) return false;
		if (core != null && !world.isLoaded(core.position().pos())) {
			world.scheduleTick(worldPosition, gate, 20);
			return false;
		}
		var node = core == null || owner == null ? null : core.resolve(world, owner);
		var subject = world.getEntity(attacker);
		if (node == null || node.claim() != null || subject == null || !subject.isAlive()) {
			attacker = null;
			damage = 0;
			setChanged();
			return false;
		}
		int maximum = durability();
		if (!gate.isOpen(state) && damage < maximum && subject.distanceToSqr(worldPosition.getCenter()) <= 9) {
			damage = Math.min(maximum, damage + 20);
			setChanged();
		}
		if (damage == maximum && !gate.isOpen(state) && gate.complete(world, worldPosition, state)) gate.setOpen(null, world, state, worldPosition, true);
		world.scheduleTick(worldPosition, gate, 20);
		return damage == maximum;
	}

	DoorAccess(BlockPos pos, BlockState state) {
		super(state.getBlock() instanceof FrameControl ? FacilityBlocks.FRAME_ENTITY.get() : FacilityBlocks.ACCESS.get(), pos, state);
	}

	boolean frameBound() { return frameBound; }

	boolean bindFrame(ServerPlayer player) {
		if (player.level() != level || player.isSpectator() || !player.isAlive() || owner != null && !owner.equals(player.getUUID())) return false;
		var first = FrameControl.frame(worldPosition, getBlockState());
		if (!level.isLoaded(first) || !FrameControl.isFrame(level.getBlockState(first), level.getBlockState(first.above()))) return false;
		frameBound = true;
		initialize(player);
		return true;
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
		if (!(state.getBlock() instanceof AirlockBlock gate) || gate.isOpen(state) || !gate.complete(world, pos, state)) return false;
		return !FrameControl.isNode(state) || !world.getBlockState(FrameControl.frame(pos, state)).getValue(DoorBlock.OPEN);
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
			attacker = null;
			damage = 0;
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
		damage = Math.clamp(input.getIntOr("damage", 0), 0, durability());
		attacker = input.read("attacker", UUIDUtil.CODEC).orElse(null);
		if (getBlockState().getBlock() instanceof FrameControl) {
			var first = FrameControl.frame(worldPosition, getBlockState());
			frameBound = input.read("door_frame", BlockPos.CODEC.listOf()).orElse(List.of()).equals(List.of(first, first.above()));
		}
		if (owner == null) core = null;
	}

	@Override protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.storeNullable("owner", UUIDUtil.CODEC, owner);
		output.store("door", UUIDUtil.CODEC, id);
		output.storeNullable("core", Link.CODEC, core);
		output.storeNullable("partner", Link.CODEC, partner);
		output.putInt("damage", damage);
		output.storeNullable("attacker", UUIDUtil.CODEC, attacker);
		if (frameBound) {
			var first = FrameControl.frame(worldPosition, getBlockState());
			output.store("door_frame", BlockPos.CODEC.listOf(), List.of(first, first.above()));
		}
	}
}
