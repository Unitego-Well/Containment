package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;

class StationBlock extends BaseEntityBlock {
	enum Kind { CORE, TERMINAL, CONSOLE, BENCH, ALARM, ARCHIVE }

	final Kind kind;
	private final MapCodec<StationBlock> codec;

	StationBlock(Properties properties, Kind kind) {
		super(properties);
		this.kind = kind;
		this.codec = simpleCodec(next -> new StationBlock(next, kind));
	}

	@Override
	protected MapCodec<? extends StationBlock> codec() { return codec; }

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(BlockStateProperties.HORIZONTAL_FACING);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection());
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationNode(pos, state); }

	@Override
	public <Node extends BlockEntity> BlockEntityTicker<Node> getTicker(Level level, BlockState state, BlockEntityType<Node> type) {
		if (level.isClientSide()) return null;
		if (kind == Kind.ALARM) return createTickerHelper(type, FacilityBlocks.STATION_ENTITY.get(),
				(world, position, block, node) -> node.tickAlarm());
		if (kind != Kind.CORE) return null;
		return createTickerHelper(type, FacilityBlocks.CORE_ENTITY.get(), (world, position, block, node) -> node.tickCore());
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
		if (placer instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof StationNode node) node.initialize(player);
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
	                                      InteractionHand hand, BlockHitResult hit) {
		if (kind == Kind.CORE && stack.getItem() instanceof AwakeningCatalyst) return InteractionResult.PASS;
		if (kind == Kind.CORE && stack.is(FacilityBlocks.SEALER.get())) {
			if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof StationNode node) {
				StationDialogs.notify(actor, SpecimenIntake.seal(actor, node) ? "success" : "failed");
			}
			return InteractionResult.SUCCESS;
		}
		if (kind == Kind.CORE && stack.is(FacilityBlocks.EGG.get())) {
			if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof StationNode node) {
				StationDialogs.notify(actor, SpecimenIntake.place(actor, node, stack) ? "registered" : "failed");
			}
			return InteractionResult.SUCCESS;
		}
		if (!stack.is(FacilityBlocks.LINKER.get())) return super.useItemOn(stack, state, level, pos, player, hand, hit);
		if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof StationNode node) node.link(actor, stack);
		return InteractionResult.SUCCESS;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof StationNode node) StationDialogs.open(actor, node);
		return InteractionResult.SUCCESS;
	}
}
