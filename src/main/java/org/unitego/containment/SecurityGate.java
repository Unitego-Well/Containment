package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.AABB;

final class SecurityGate extends AirlockBlock {
	static final BooleanProperty LARGE = BooleanProperty.create("large");
	private final MapCodec<SecurityGate> codec;
	private final boolean energy;

	SecurityGate(Properties properties, boolean energy) {
		super(properties);
		this.energy = energy;
		codec = simpleCodec(next -> new SecurityGate(next, energy));
		registerDefaultState(defaultBlockState().setValue(LARGE, false));
	}

	@Override public MapCodec<SecurityGate> codec() { return codec; }

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(LARGE);
	}

	static BlockPos cell(BlockPos anchor, Direction facing, int index) {
		return anchor.relative(facing.getClockWise(), index / 3).above(index % 3);
	}

	static BlockState part(Direction facing, int index) {
		return FacilityBlocks.PART.get().defaultBlockState().setValue(FACING, facing).setValue(GatePart.INDEX, index);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		var level = context.getLevel();
		for (int index = 0; index < 6; index++) {
			var pos = cell(context.getClickedPos(), context.getHorizontalDirection(), index);
			if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)
					|| !level.getBlockState(pos).canBeReplaced(context)) return null;
		}
		var state = super.getStateForPlacement(context);
		return state == null ? null : state.setValue(LARGE, true);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
		if (!state.getValue(LARGE)) {
			super.setPlacedBy(level, pos, state, placer, stack);
			return;
		}
		var facing = state.getValue(FACING);
		initialize(level, pos, placer);
		for (int index = 1; index < 6; index++) {
			if (!level.setBlock(cell(pos, facing, index), part(facing, index), UPDATE_ALL)) {
				level.destroyBlock(pos, true);
				return;
			}
		}
	}

	@Override
	protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
	                                 Direction direction, BlockPos neighbor, BlockState adjacent, RandomSource random) {
		return state.getValue(LARGE) ? state : super.updateShape(state, level, ticks, pos, direction, neighbor, adjacent, random);
	}

	@Override
	boolean complete(ServerLevel level, BlockPos anchor, BlockState state) {
		if (!state.getValue(LARGE)) return super.complete(level, anchor, state);
		var facing = state.getValue(FACING);
		for (int index = 1; index < 6; index++) {
			var pos = cell(anchor, facing, index);
			if (!level.isLoaded(pos) || level.getBlockState(pos) != part(facing, index).setValue(OPEN, state.getValue(OPEN))) return false;
		}
		return true;
	}

	boolean field(ServerLevel level, BlockPos anchor, BlockState state) {
		return energy && state.getValue(LARGE) && !isOpen(state) && level.hasNeighborSignal(anchor.above(2)) && complete(level, anchor, state);
	}

	@Override
	AABB occupancy(BlockPos lower, BlockState state) {
		return state.getValue(LARGE) ? new AABB(lower).minmax(new AABB(cell(lower, state.getValue(FACING), 5))) : super.occupancy(lower, state);
	}

	@Override
	public void setOpen(Entity source, Level level, BlockState state, BlockPos pos, boolean open) {
		if (state.getValue(LARGE) && level instanceof ServerLevel server) {
			if (!complete(server, pos, state)) return;
			var facing = state.getValue(FACING);
			for (int index = 1; index < 6; index++) {
				server.setBlock(cell(pos, facing, index), part(facing, index).setValue(OPEN, open), UPDATE_CLIENTS);
			}
		}
		super.setOpen(source, level, state, pos, open);
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean piston) {
		super.affectNeighborsAfterRemoval(state, level, pos, piston);
		if (!state.getValue(LARGE)) return;
		var facing = state.getValue(FACING);
		for (int index = 1; index < 6; index++) {
			var cell = cell(pos, facing, index);
			if (level.isLoaded(cell) && level.getBlockState(cell) == part(facing, index).setValue(OPEN, isOpen(state))) {
				level.removeBlock(cell, false);
			}
		}
	}
}
