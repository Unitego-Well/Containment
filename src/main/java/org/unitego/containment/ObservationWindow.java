package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class ObservationWindow extends TransparentBlock {
	private static final MapCodec<ObservationWindow> CODEC = simpleCodec(ObservationWindow::new);
	ObservationWindow(Properties properties) { super(properties); }
	@Override protected MapCodec<ObservationWindow> codec() { return CODEC; }
	@Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(BlockStateProperties.HORIZONTAL_FACING);
	}
	@Override public BlockState getStateForPlacement(BlockPlaceContext context) {
		return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
	}

	static boolean allows(Vec3 observer, BlockPos window, Direction facing) {
		var center = window.getCenter();
		return (observer.x - center.x) * facing.getStepX() + (observer.z - center.z) * facing.getStepZ() > 0;
	}

	static ClipContext sight(Vec3 from, Vec3 to) {
		return new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()) {
			@Override public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos position) {
				if (state.getBlock() instanceof ObservationWindow) {
					return allows(from, position, state.getValue(BlockStateProperties.HORIZONTAL_FACING)) ? Shapes.empty() : Shapes.block();
				}
				return super.getBlockShape(state, world, position);
			}
		};
	}
}
