package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;

final class AlarmBlock extends StationBlock {
	static final BooleanProperty LIT = BlockStateProperties.LIT;
	private static final MapCodec<AlarmBlock> CODEC = simpleCodec(AlarmBlock::new);
	AlarmBlock(Properties properties) {
		super(properties, Kind.ALARM);
		registerDefaultState(defaultBlockState().setValue(LIT, false));
	}
	@Override protected MapCodec<AlarmBlock> codec() { return CODEC; }
	@Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(LIT);
	}
	@Override protected boolean isSignalSource(BlockState state) { return true; }
	@Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
		return state.getValue(LIT) ? 15 : 0;
	}
	@Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!level.isClientSide() && !player.isSpectator()) level.setBlock(pos, state.cycle(LIT), UPDATE_ALL);
		return InteractionResult.SUCCESS;
	}
}
