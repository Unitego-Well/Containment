package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import static net.minecraft.world.level.block.DoorBlock.FACING;
import static net.minecraft.world.level.block.DoorBlock.OPEN;

final class GatePart extends Block {
	static final IntegerProperty INDEX = IntegerProperty.create("part", 1, 5);

	GatePart(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(OPEN, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, OPEN, INDEX);
	}

	static BlockPos anchor(BlockPos pos, BlockState state) {
		int index = state.getValue(INDEX);
		return pos.relative(state.getValue(FACING).getCounterClockWise(), index / 3).below(index % 3);
	}

	private static boolean matches(BlockState controller, BlockState state) {
		return controller.getBlock() instanceof SecurityGate && controller.getValue(SecurityGate.LARGE)
				&& state.getValue(FACING) == controller.getValue(FACING);
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
	                                      InteractionHand hand, BlockHitResult hit) {
		var anchor = anchor(pos, state);
		if (!level.isLoaded(anchor)) return InteractionResult.FAIL;
		var base = level.getBlockState(anchor);
		return matches(base, state) ? ((SecurityGate) base.getBlock()).useItemOn(stack, base, level, anchor, player, hand, hit) : InteractionResult.FAIL;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		var anchor = anchor(pos, state);
		if (!level.isLoaded(anchor)) return InteractionResult.FAIL;
		var base = level.getBlockState(anchor);
		return matches(base, state) ? ((SecurityGate) base.getBlock()).useWithoutItem(base, level, anchor, player, hit) : InteractionResult.FAIL;
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean piston) {
		super.affectNeighborsAfterRemoval(state, level, pos, piston);
		var anchor = anchor(pos, state);
		if (level.isLoaded(anchor) && matches(level.getBlockState(anchor), state)) level.destroyBlock(anchor, true);
	}

	@Override
	protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(OPEN) ? Shapes.empty() : Shapes.block();
	}
}
