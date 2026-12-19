package org.unitego.containment;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Locale;

class AirlockBlock extends DoorBlock implements EntityBlock {
	enum Lamp implements StringRepresentable {
		STANDBY(4), WORKING(7), ALERT(10);
		final int light;
		Lamp(int light) { this.light = light; }
		@Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
	}

	static final EnumProperty<Lamp> LAMP = EnumProperty.create("lamp", Lamp.class);
	private static final MapCodec<AirlockBlock> CODEC = simpleCodec(AirlockBlock::new);

	AirlockBlock(Properties properties) {
		super(BlockSetType.IRON, properties);
		registerDefaultState(defaultBlockState().setValue(LAMP, Lamp.STANDBY));
	}

	@Override public MapCodec<? extends AirlockBlock> codec() { return CODEC; }
	@Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new DoorAccess(pos, state); }

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		initialize(level, pos, placer);
	}

	void initialize(Level level, BlockPos pos, LivingEntity placer) {
		if (placer instanceof ServerPlayer actor && level.getBlockEntity(pos) instanceof DoorAccess access) access.initialize(actor);
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
	                                      InteractionHand hand, BlockHitResult hit) {
		if (!stack.is(FacilityBlocks.LINKER.get())) return super.useItemOn(stack, state, level, pos, player, hand, hit);
		var lower = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
		if (player instanceof ServerPlayer actor && level.getBlockEntity(lower) instanceof DoorAccess access) {
			boolean success = access.select(actor, stack);
			StationDialogs.notify(actor, success ? (stack.has(FacilityBlocks.LINK.get()) ? "select_door" : "success") : "failed");
		}
		return InteractionResult.SUCCESS;
	}
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		var state = super.getStateForPlacement(context);
		return state == null ? null : state.setValue(POWERED, false).setValue(OPEN, false);
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		super.createBlockStateDefinition(builder);
		builder.add(LAMP);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (level instanceof ServerLevel server && !player.isSpectator()) {
			var lower = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
			var base = server.getBlockState(lower);
			if (!base.is(this) || !complete(server, lower, base)) return InteractionResult.FAIL;
			if (isOpen(base)) closeWhenClear(server, lower, base);
			else {
				if (player instanceof ServerPlayer actor && server.getBlockEntity(lower) instanceof DoorAccess access
						&& !access.permits(actor)) return InteractionResult.FAIL;
				if (!openFor(server, lower, base, 20)) return InteractionResult.FAIL;
			}
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		if (level.getBlockEntity(pos) instanceof DoorAccess access && access.underAttack(level, this, state)) return;
		if (isOpen(state)) closeWhenClear(level, pos, state);
	}

	boolean complete(ServerLevel level, BlockPos lower, BlockState state) {
		var top = level.getBlockState(lower.above());
		return state.getValue(HALF) == DoubleBlockHalf.LOWER && top.is(this) && top.getValue(HALF) == DoubleBlockHalf.UPPER
				&& top.getValue(FACING) == state.getValue(FACING) && top.getValue(OPEN) == state.getValue(OPEN)
				&& top.getValue(HINGE) == state.getValue(HINGE);
	}

	boolean openFor(ServerLevel level, BlockPos lower, BlockState state, int duration) {
		return openFor(level, lower, state, duration, null);
	}

	boolean openFor(ServerLevel level, BlockPos lower, BlockState state, int duration, EmployeeRoute route) {
		if (!complete(level, lower, state)) return false;
		if (level.getBlockEntity(lower) instanceof DoorAccess access && !access.canOpen(level, route)) return false;
		setOpen(null, level, state, lower, true);
		level.scheduleTick(lower, this, duration);
		return true;
	}

	AABB occupancy(BlockPos lower, BlockState state) { return new AABB(lower).minmax(new AABB(lower.above())); }

	void closeWhenClear(ServerLevel level, BlockPos lower, BlockState state) {
		var bounds = occupancy(lower, state);
		if (level.getEntitiesOfClass(LivingEntity.class, bounds, entity -> entity.isAlive() && !entity.isSpectator()).isEmpty()) {
			setOpen(null, level, state, lower, false);
		} else {
			level.scheduleTick(lower, this, 5);
		}
	}

	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation, boolean piston) {}
}
