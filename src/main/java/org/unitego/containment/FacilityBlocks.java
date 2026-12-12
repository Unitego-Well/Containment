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

import java.util.function.Function;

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
	static final DeferredBlock<StationBlock> ARCHIVE = station("special_archive_terminal", StationBlock.Kind.ARCHIVE);
	static final DeferredBlock<AirlockBlock> DOOR = BLOCKS.registerBlock("airtight_door", AirlockBlock::new,
			properties -> properties.strength(4, 12).noOcclusion().pushReaction(PushReaction.BLOCK)
					.lightLevel(state -> state.getValue(AirlockBlock.HALF) == DoubleBlockHalf.UPPER
							? state.getValue(AirlockBlock.LAMP).light : 0));
	static final DeferredItem<BlockItem> DOOR_ITEM = ITEMS.registerSimpleBlockItem(DOOR);
	static final DeferredBlock<SecurityGate> BLAST = gate("heavy_blast_door", 8, 16, false);
	static final DeferredBlock<SecurityGate> ENERGY = gate("qliphoth_energy_gate", 12, 24, true);
	static final DeferredBlock<GatePart> PART = BLOCKS.registerBlock("containment_gate_part", GatePart::new,
			properties -> properties.strength(8, 16).noOcclusion().noLootTable().pushReaction(PushReaction.BLOCK));
	static final DeferredBlock<Block> SUPPRESSOR = utility("qliphoth_suppressor", Block::new, false);
	static final DeferredBlock<ObservationWindow> WINDOW = utility("blast_observation_window", ObservationWindow::new, true);
	static final DeferredBlock<FrameControl> FRAME = utility("custom_door_node", FrameControl::new, true);
	static final DeferredBlock<AlarmBlock> ALARM = BLOCKS.registerBlock("containment_alarm_lamp", AlarmBlock::new,
			properties -> properties.strength(3, 8).pushReaction(PushReaction.BLOCK).lightLevel(state -> state.getValue(AlarmBlock.LIT) ? 15 : 0));
	static final DeferredItem<BlockItem> ALARM_ITEM = ITEMS.registerSimpleBlockItem(ALARM);
	static final DeferredItem<Item> LINKER = ITEMS.registerItem("facility_linker", Item::new, properties -> properties.stacksTo(1));
	static final DeferredItem<Item> EGG = ITEMS.registerItem("dormant_egg", Item::new, properties -> properties.stacksTo(1));
	static final DeferredItem<Item> TRACE = ITEMS.registerItem("anomaly_trace_carrier", Item::new);
	static final DeferredItem<Item> ECHO = ITEMS.registerItem("echo_shard", Item::new);
	static final DeferredItem<Item> REPRESSOR = ITEMS.registerItem("repression_suppressor", Item::new, properties -> properties.stacksTo(1));
	static final DeferredItem<Item> SEALER = ITEMS.registerItem("relocation_sealer", Item::new, properties -> properties.stacksTo(1));
	static final DeferredItem<Item> ENCAPSULATOR = ITEMS.registerItem("containment_encapsulator", Item::new, properties -> properties.stacksTo(1));
	static final DeferredItem<AwakeningCatalyst> ZAYIN = catalyst("zayin", 1);
	static final DeferredItem<AwakeningCatalyst> TETH = catalyst("teth", 2);
	static final DeferredItem<AwakeningCatalyst> HE = catalyst("he", 3);
	static final DeferredItem<AwakeningCatalyst> WAW = catalyst("waw", 4);
	static final DeferredItem<AwakeningCatalyst> ALEPH = catalyst("aleph", 5);
	static final DeferredItem<BorrowedTool> LOAN = ITEMS.registerItem("borrowed_abnormality_tool", BorrowedTool::new);
	static final DeferredHolder<DataComponentType<?>, DataComponentType<BorrowedTool.Receipt>> RECEIPT = COMPONENTS.register(
			"borrowed_abnormality_tool", () -> DataComponentType.<BorrowedTool.Receipt>builder().persistent(BorrowedTool.Receipt.CODEC)
					.networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(BorrowedTool.Receipt.CODEC)).build());
	static final DeferredHolder<DataComponentType<?>, DataComponentType<Intake.Egg>> TOKEN = COMPONENTS.register(
			"dormant_egg", () -> DataComponentType.<Intake.Egg>builder().persistent(Intake.Egg.CODEC)
					.networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Intake.Egg.CODEC)).build());
	static final DeferredHolder<DataComponentType<?>, DataComponentType<StationNode.Link>> LINK = COMPONENTS.register(
			"facility_linker", () -> DataComponentType.<StationNode.Link>builder().persistent(StationNode.Link.CODEC)
					.networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(StationNode.Link.CODEC)).build());
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StationNode>> CORE_ENTITY = ENTITIES.register(
			"containment_core", () -> new BlockEntityType<>(StationNode::new, true, CORE.get()));
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DoorAccess>> ACCESS = ENTITIES.register(
			"door_access", () -> new BlockEntityType<>(DoorAccess::new, true, DOOR.get(), BLAST.get(), ENERGY.get()));
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DoorAccess>> FRAME_ENTITY = ENTITIES.register(
			"custom_door_node", () -> new BlockEntityType<>(DoorAccess::new, true, FRAME.get()));
	static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StationNode>> STATION_ENTITY = ENTITIES.register(
			"facility_station", () -> new BlockEntityType<>(StationNode::new, true, TERMINAL.get(), CONSOLE.get(), BENCH.get(), ALARM.get(), ARCHIVE.get()));

	private static DeferredItem<AwakeningCatalyst> catalyst(String name, int rating) {
		return ITEMS.registerItem("awakening_catalyst_" + name, properties -> new AwakeningCatalyst(properties, rating));
	}

	private static DeferredBlock<StationBlock> station(String name, StationBlock.Kind kind) {
		var block = BLOCKS.registerBlock(name, properties -> new StationBlock(properties, kind), properties ->
				(kind == StationBlock.Kind.CORE ? properties.strength(4, 12).requiresCorrectToolForDrops()
						: properties.strength(3, 8)).pushReaction(PushReaction.BLOCK));
		ITEMS.registerSimpleBlockItem(block);
		return block;
	}

	private static DeferredBlock<SecurityGate> gate(String name, float hardness, float resistance, boolean energy) {
		var block = BLOCKS.registerBlock(name, properties -> new SecurityGate(properties, energy), properties ->
				properties.strength(hardness, resistance).noOcclusion().pushReaction(PushReaction.BLOCK));
		ITEMS.registerSimpleBlockItem(block);
		return block;
	}

	private static <Type extends Block> DeferredBlock<Type> utility(String name, Function<Block.Properties, Type> factory, boolean glass) {
		var block = BLOCKS.registerBlock(name, factory, properties -> {
			properties.strength(5, 12);
			return glass ? properties.noOcclusion() : properties;
		});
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
				for (var item : ITEMS.getEntries()) if (item.get() != EGG.get() && item.get() != LOAN.get()) event.accept(item.get());
			}
		});
	}
}
