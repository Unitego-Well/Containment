package org.unitego.containment;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

final class FacilityBlocks {
	private static final String NAMESPACE = "lobecorp";
	private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(NAMESPACE);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(NAMESPACE);
	private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, NAMESPACE);
	private static final DeferredRegister<DataComponentType<?>> COMPONENTS = DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, NAMESPACE);

	static final DeferredBlock<StationBlock> CORE = station("containment_core", StationBlock.Kind.CORE);
	static final DeferredBlock<StationBlock> TERMINAL = station("work_terminal", StationBlock.Kind.TERMINAL);
	static final DeferredBlock<StationBlock> CONSOLE = station("facility_console", StationBlock.Kind.CONSOLE);
	static final DeferredBlock<StationBlock> BENCH = station("ego_research_bench", StationBlock.Kind.BENCH);
	static final DeferredBlock<AirlockBlock> DOOR = BLOCKS.registerBlock("airtight_door", AirlockBlock::new,
			properties -> properties.strength(4, 12).noOcclusion().pushReaction(PushReaction.BLOCK)
					.lightLevel(state -> state.getValue(AirlockBlock.HALF) == DoubleBlockHalf.UPPER
							? state.getValue(AirlockBlock.LAMP).light : 0));
	static final DeferredItem<BlockItem> DOOR_ITEM = ITEMS.registerSimpleBlockItem(DOOR);
	static final DeferredItem<Item> LINKER = ITEMS.registerItem("facility_linker", Item::new, properties -> properties.stacksTo(1));
	static final DeferredHolder<DataComponentType<?>, DataComponentType<StationNode.Link>> LINK = COMPONENTS.register(
			"facility_linker", () -> DataComponentType.<StationNode.Link>builder().persistent(StationNode.Link.CODEC)
					.networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(StationNode.Link.CODEC)).build());
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StationNode>> CORE_ENTITY = ENTITIES.register(
			"containment_core", () -> new BlockEntityType<>(StationNode::new, true, CORE.get()));
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StationNode>> STATION_ENTITY = ENTITIES.register(
			"facility_station", () -> new BlockEntityType<>(StationNode::new, true, TERMINAL.get(), CONSOLE.get(), BENCH.get()));

	private static DeferredBlock<StationBlock> station(String name, StationBlock.Kind kind) {
		var block = BLOCKS.registerBlock(name, properties -> new StationBlock(properties, kind), properties ->
				(kind == StationBlock.Kind.CORE ? properties.strength(4, 12).requiresCorrectToolForDrops()
						: properties.strength(3, 8)).pushReaction(PushReaction.BLOCK));
		ITEMS.registerSimpleBlockItem(block);
		return block;
	}

	static void init(IEventBus bus) {
		COMPONENTS.register(bus);
		BLOCKS.register(bus);
		ENTITIES.register(bus);
		ITEMS.register(bus);
		bus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
				for (var item : ITEMS.getEntries()) event.accept(item.get());
			}
		});
	}
}
