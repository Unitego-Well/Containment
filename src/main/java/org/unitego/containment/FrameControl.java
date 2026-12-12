package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class FrameControl extends AirlockBlock {
	static final BooleanProperty NODE = BooleanProperty.create("node");
	private static final MapCodec<FrameControl> CODEC = simpleCodec(FrameControl::new);
	FrameControl(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(NODE, false));
	}
	@Override public MapCodec<FrameControl> codec() { return CODEC; }
	@Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(NODE);
	}
	@Override public BlockState getStateForPlacement(BlockPlaceContext context) {
		return defaultBlockState().setValue(NODE, true).setValue(FACING, context.getHorizontalDirection());
	}
	@Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
		if (state.getValue(NODE)) initialize(level, pos, placer);
		else super.setPlacedBy(level, pos, state, placer, stack);
	}
	@Override protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
	                                           Direction direction, BlockPos neighbor, BlockState adjacent, RandomSource random) {
		return state.getValue(NODE) ? state : super.updateShape(state, level, ticks, pos, direction, neighbor, adjacent, random);
	}
	static BlockPos frame(BlockPos node, BlockState state) { return node.relative(state.getValue(FACING).getClockWise()); }
	static boolean isNode(BlockState state) { return state.getBlock() instanceof FrameControl && state.getValue(NODE); }
	static boolean isFrame(BlockState lower, BlockState upper) {
		return lower.getBlock() instanceof DoorBlock && !(lower.getBlock() instanceof AirlockBlock) && upper.is(lower.getBlock())
				&& lower.getValue(HALF) == DoubleBlockHalf.LOWER && upper.getValue(HALF) == DoubleBlockHalf.UPPER
				&& lower.getValue(FACING) == upper.getValue(FACING) && lower.getValue(HINGE) == upper.getValue(HINGE)
				&& lower.getValue(OPEN) == upper.getValue(OPEN);
	}
	@Override boolean complete(ServerLevel level, BlockPos pos, BlockState state) {
		if (!state.getValue(NODE)) return super.complete(level, pos, state);
		var frame = frame(pos, state);
		return level.isLoaded(frame) && level.getBlockEntity(pos) instanceof DoorAccess access && access.frameBound()
				&& isFrame(level.getBlockState(frame), level.getBlockState(frame.above()));
	}
	@Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
	                                               InteractionHand hand, BlockHitResult hit) {
		if (state.getValue(NODE) && stack.is(FacilityBlocks.LINKER.get()) && !stack.has(FacilityBlocks.LINK.get())
				&& level.getBlockEntity(pos) instanceof DoorAccess access && !access.frameBound()) {
			if (player instanceof ServerPlayer actor) StationDialogs.notify(actor, access.bindFrame(actor) ? "success" : "failed");
			return InteractionResult.SUCCESS;
		}
		return super.useItemOn(stack, state, level, pos, player, hand, hit);
	}
	@Override protected boolean isSignalSource(BlockState state) { return state.getValue(NODE); }
	@Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
		return state.getValue(NODE) && isOpen(state) ? 15 : 0;
	}
	@Override public void setOpen(Entity source, Level level, BlockState state, BlockPos pos, boolean open) {
		super.setOpen(source, level, state, pos, open);
		if (state.getValue(NODE)) level.updateNeighborsAt(pos, this);
	}
	@Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(NODE) ? Shapes.block() : super.getShape(state, level, pos, context);
	}
	@Override AABB occupancy(BlockPos lower, BlockState state) {
		return state.getValue(NODE) ? new AABB(frame(lower, state)).expandTowards(0, 1, 0) : super.occupancy(lower, state);
	}
}
