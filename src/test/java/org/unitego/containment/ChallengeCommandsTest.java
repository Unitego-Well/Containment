package org.unitego.containment;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.unitego.containment.Challenges.Run;
import org.unitego.seedoflight.api.containment.ChallengeRules;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChallengeCommandsTest {
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final SavedDataStorage storage = mock(SavedDataStorage.class);
	private final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
	private final FacilityLedger ledger = new FacilityLedger();
	private final UUID owner = UUID.randomUUID();
	private final UUID facility = ledger.create(owner);
	private final UUID traceId = new UUID(0, 1);
	private final UUID ordealId = new UUID(0, 2);
	private final ChallengeRoute route = ChallengeRoute.create(Level.NETHER, BlockPos.ZERO, Direction.EAST, Mode.TRACE);
	private final Run trace = new Run(owner, facility, 0, Mode.TRACE, route, Mode.TRACE.defaults, 3600, 3100, 20);

	@BeforeEach void setup() {
		doReturn(level).when(server).overworld();
		when(level.getDataStorage()).thenReturn(storage);
		when(level.getGameTime()).thenReturn(3100L);
		register(dispatcher);
	}

	private static void register(CommandDispatcher<CommandSourceStack> target) {
		NeoForge.EVENT_BUS.post(new RegisterCommandsEvent(target, Commands.CommandSelection.DEDICATED,
				mock(CommandBuildContext.class)));
	}

	private CommandSourceStack source(CommandSource output, PermissionSet permissions) {
		return new CommandSourceStack(output, Vec3.ZERO, Vec2.ZERO, level, permissions, "test",
				Component.empty(), server, null);
	}

	private void query(String command, int result, Component... messages) throws CommandSyntaxException {
		var output = mock(CommandSource.class);
		when(output.acceptsSuccess()).thenReturn(true);
		var operator = source(output, Permissions.COMMANDS_GAMEMASTER::equals);
		assertEquals(result, dispatcher.execute("lobecorp " + command, operator));
		var feedback = ArgumentCaptor.forClass(Component.class);
		verify(output, times(messages.length)).sendSystemMessage(feedback.capture());
		assertEquals(List.of(messages), feedback.getAllValues());
		verify(output, never()).shouldInformAdmins();
	}

	@Test void registersOncePerDispatcherAndLeavesSiblingCommandsIntact() throws CommandSyntaxException {
		var reloaded = spy(new CommandDispatcher<CommandSourceStack>());
		reloaded.register(Commands.literal("lobecorp").then(Commands.literal("debug").executes(context -> 17)));
		clearInvocations(reloaded);
		register(reloaded);
		verify(reloaded).register(argThat(root -> root.getLiteral().equals("lobecorp")));
		var operator = source(CommandSource.NULL, PermissionSet.ALL_PERMISSIONS);
		assertEquals(17, reloaded.execute("lobecorp debug", operator));
		var root = reloaded.getRoot().getChild("lobecorp");
		for (var name : List.of("encounter", "horde")) {
			var branch = root.getChild(name);
			assertEquals(2, branch.getChildren().size());
			assertNotNull(branch.getChild("list").getCommand());
			assertNotNull(branch.getChild("stats").getCommand());
		}
	}

	@Test void rejectsEveryUnprivilegedQueryBeforeReadingTheWorld() {
		var guest = source(CommandSource.NULL, PermissionSet.NO_PERMISSIONS);
		for (var command : List.of("encounter list", "encounter stats", "horde list", "horde stats")) {
			assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("lobecorp " + command, guest));
		}
		verifyNoInteractions(storage);
	}

	@Test void emptyWorldAndMissingLedgerDoNotCreateSavedData() throws CommandSyntaxException {
		var empty = Component.translatable("commands.containment.challenge.empty");
		query("encounter list", 0, empty);
		query("encounter stats", 1, Component.translatable("commands.containment.encounter.stats", 0));
		verify(storage, never()).get(FacilityLedger.TYPE);
		when(storage.get(Challenges.TYPE)).thenReturn(new Challenges(Map.of(traceId, trace)));
		query("horde list", 0, empty);
		query("horde stats", 1, Component.translatable("commands.containment.horde.stats", 0, 0L));
		verify(storage, never()).computeIfAbsent(any());
	}

	@Test void bothQueriesReadRestoredRunsAcrossDimensionsAndRecheckShiftAndExpiry() throws CommandSyntaxException {
		assertTrue(ledger.begin(owner, facility, 100));
		assertTrue(ledger.schedule(facility, UUID.randomUUID(), 2400));
		long shift = ledger.shiftRevision(facility);
		assertTrue(ledger.markOrdeal(owner, facility, shift, 1));
		var rules = new ChallengeRules(true, 2000, 128, 1, 10, 100, 1, 0);
		var path = ChallengeRoute.create(Level.OVERWORLD, BlockPos.ZERO, Direction.WEST, Mode.ORDEAL);
		var ordeal = new Run(owner, facility, shift, Mode.ORDEAL, path, rules, 4500, 3000, 5);
		var challenges = new Challenges(Map.of(ordealId, ordeal, traceId, trace));
		var saved = Challenges.CODEC.encodeStart(NbtOps.INSTANCE, challenges).getOrThrow();
		var accounts = FacilityLedger.CODEC.encodeStart(NbtOps.INSTANCE, ledger).getOrThrow();
		var restored = Challenges.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		var restoredLedger = FacilityLedger.CODEC.parse(NbtOps.INSTANCE, accounts).getOrThrow();
		when(storage.get(Challenges.TYPE)).thenReturn(restored);
		when(storage.get(FacilityLedger.TYPE)).thenReturn(restoredLedger);

		var archive = Component.translatable("commands.containment.challenge.entry", traceId.toString(),
				"lobecorp:special_archive/trace", 700L);
		var cleanup = Component.translatable("commands.containment.challenge.entry", ordealId.toString(),
				"lobecorp:midnight_cleanup", 600L);
		query("encounter list", 2, archive, cleanup);
		query("horde list", 2, archive, cleanup);
		query("encounter stats", 1, Component.translatable("commands.containment.encounter.stats", 2));
		query("horde stats", 1, Component.translatable("commands.containment.horde.stats", 2, 1L));
		assertFalse(restoredLedger.isDirty());
		assertTrue(restoredLedger.terminate(owner, facility, 0));
		assertTrue(restoredLedger.begin(owner, facility, 100));
		query("horde list", 1, archive);
		query("horde stats", 1, Component.translatable("commands.containment.horde.stats", 1, 0L));
		when(level.getGameTime()).thenReturn(3600L);
		query("encounter list", 0, Component.translatable("commands.containment.challenge.empty"));
		query("encounter stats", 1, Component.translatable("commands.containment.encounter.stats", 0));
		assertFalse(restored.isDirty());
		assertEquals(saved, Challenges.CODEC.encodeStart(NbtOps.INSTANCE, restored).getOrThrow());
	}

	@Test void uncommittedSpawnsAndInvalidOwnersStayHiddenBetweenTicks() throws CommandSyntaxException {
		var pending = new Run(owner, facility, 0, Mode.TRACE, route, trace.rules(), 4300, 3100, 0);
		var foreign = new Run(UUID.randomUUID(), facility, 0, Mode.TRACE, route, trace.rules(), 3600, 3100, 1);
		var state = new Challenges(Map.of(traceId, pending, UUID.randomUUID(), foreign));
		when(storage.get(Challenges.TYPE)).thenReturn(state);
		when(storage.get(FacilityLedger.TYPE)).thenReturn(ledger);
		query("encounter list", 0, Component.translatable("commands.containment.challenge.empty"));
		assertFalse(state.isDirty());
	}
}
