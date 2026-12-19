package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.containment.ConductorPanel.Control;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.containment.conductor.ConductorUnitData;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;
import org.unitego.seedoflight.api.control.Stun;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SweeperWorkTest {
	private static final DeferredHolder<AttachmentType<?>, AttachmentType<ConductorUnitData>> UNIT =
			DeferredHolder.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Identifier.parse("lobecorp:conductor_control_unit"));
	private static final Offer CLEANUP = new Offer(Identifier.parse("lobecorp:sweeper_sweep"), false, 0);
	private static final Offer REASSEMBLE = new Offer(Identifier.parse("lobecorp:sweeper_reassemble"), false, 0);
	private final ConductorData data = new ConductorData();
	private final ConductorPanel panel = new ConductorPanel();
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final ServerPlayer owner = mock(ServerPlayer.class);
	private final Sweeper worker = mock(Sweeper.class);
	private final UUID id = UUID.randomUUID();
	private final UUID supervisor = UUID.randomUUID();
	private final String team = "supervisor/" + supervisor;
	private MockedStatic<CombatRelations> relations;
	private int now;

	@BeforeEach void setup() {
		relations = mockStatic(CombatRelations.class);
		var combat = mock(CombatRelations.class);
		relations.when(() -> CombatRelations.get(server)).thenReturn(combat);
		var storage = mock(SavedDataStorage.class);
		doReturn(data).when(storage).computeIfAbsent(any());
		when(server.isSameThread()).thenReturn(true);
		when(server.overworld()).thenReturn(level);
		when(server.getAllLevels()).thenReturn(List.of(level));
		when(server.getTickCount()).thenAnswer(call -> now);
		when(level.getServer()).thenReturn(server);
		when(level.getDataStorage()).thenReturn(storage);
		when(level.dimension()).thenReturn(Level.OVERWORLD);
		when(level.getEntity(id)).thenReturn(worker);
		when(level.getEntitiesOfClass(eq(Mob.class), any(), any())).thenAnswer(call -> {
			Predicate<Mob> matches = call.getArgument(2);
			return matches.test(worker) ? List.of(worker) : List.of();
		});
		when(owner.level()).thenReturn(level);
		when(owner.getUUID()).thenReturn(supervisor);
		when(owner.getBoundingBox()).thenReturn(new AABB(BlockPos.ZERO));
		when(owner.permissions()).thenReturn(PermissionSet.ALL_PERMISSIONS);
		var attachment = new AtomicReference<ConductorUnitData>();
		when(worker.hasData(UNIT)).thenAnswer(call -> attachment.get() != null);
		when(worker.getData(UNIT)).thenAnswer(call -> attachment.updateAndGet(value -> value == null ? new ConductorUnitData() : value));
		when(worker.removeData(UNIT)).thenAnswer(call -> attachment.getAndSet(null));
		when(worker.getUUID()).thenReturn(id);
		when(worker.level()).thenReturn(level);
		when(worker.isAlive()).thenReturn(true);
		when(worker.position()).thenReturn(Vec3.ZERO);
		when(worker.chunkPosition()).thenReturn(ChunkPos.containing(BlockPos.ZERO));
		var navigation = mock(PathNavigation.class);
		when(worker.getNavigation()).thenReturn(navigation);
		when(worker.getDisplayName()).thenReturn(Component.literal("Sweeper"));
		doReturn(Sweeper.TYPE.get()).when(worker).getType();
		when(worker.acceptsConductorControl()).thenCallRealMethod();
		when(worker.commandSkills()).thenCallRealMethod();
		when(worker.commandSkill(any(), any())).thenCallRealMethod();
		assertSame(data, ConductorData.get(server));
		data.putTeam(team);
		assertTrue(data.join(worker, team));
	}

	@AfterEach void close() { relations.close(); }

	private Control focus() {
		return panel.control(owner, new Control(Control.EMPTY, -1, Control.EMPTY, BlockPos.ZERO, List.of(id)));
	}

	private Control cast(Control ticket, Offer offer, UUID target) {
		now++;
		return panel.control(owner, new Control(ticket.token(), Control.SKILL, target, BlockPos.ZERO, List.of(id), List.of(offer)));
	}

	@Test void selfSkillsReplaceMovementOnceAndAStaleTicketCannotRestartWork() {
		assertTrue(data.update(worker, state -> state.command(OrderType.MOVE, null, new Vec3(3, 4, 5))));
		var ticket = focus();
		assertEquals(List.of(CLEANUP, REASSEMBLE), ticket.skills());
		clearInvocations(worker);
		var cleaning = cast(ticket, CLEANUP, Control.EMPTY);
		assertEquals(-1, cleaning.action());
		assertEquals(OrderType.CLEANUP, data.unit(id).order());
		assertTrue(data.unit(id).target().isEmpty());
		verify(worker).resetOrder();
		assertNull(cast(ticket, REASSEMBLE, Control.EMPTY));
		assertEquals(-1, cast(cleaning, REASSEMBLE, Control.EMPTY).action());
		assertEquals(OrderType.REASSEMBLE, data.unit(id).order());
		verify(worker, times(2)).resetOrder();
	}

	@Test void forgedOrUnavailableWorkLeavesTheMoveIntact() {
		assertTrue(data.update(worker, state -> state.command(OrderType.MOVE, null, new Vec3(3, 4, 5))));
		var before = data.unit(id);
		var ticket = focus();
		var targeted = cast(ticket, CLEANUP, id);
		assertEquals(-2, targeted.action());
		var forged = cast(targeted, new Offer(CLEANUP.id(), true, 0), Control.EMPTY);
		assertEquals(-2, forged.action());
		when(worker.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenReturn(Map.of(REASSEMBLE.id(), 12L));
		var cooling = cast(forged, REASSEMBLE, Control.EMPTY);
		assertEquals(-2, cooling.action());
		assertEquals(new Offer(REASSEMBLE.id(), false, 12), cooling.skills().getLast());
		assertFalse(worker.commandSkill(REASSEMBLE.id(), worker));
		when(owner.permissions()).thenReturn(PermissionSet.NO_PERMISSIONS);
		var denied = cast(cooling, CLEANUP, Control.EMPTY);
		assertEquals(-2, denied.action());
		assertTrue(denied.skills().isEmpty());
		assertEquals(before, data.unit(id));
	}

	@Test void onlyCurrentOrdinaryMembersCanWorkAndEmptySearchEndsTheCommand() {
		assertFalse(worker.commandSkill(CLEANUP.id(), mock(Mob.class)));
		assertTrue(worker.commandSkill(REASSEMBLE.id(), worker));
		when(worker.getBoundingBox()).thenReturn(new AABB(BlockPos.ZERO));
		var goal = new SweeperCleanup(worker);
		assertTrue(goal.canUse());
		goal.start();
		goal.tick();
		assertEquals(OrderType.NONE, data.unit(id).order());
		assertFalse(goal.canContinueToUse());
		when(level.getEntity(id)).thenReturn(null);
		assertFalse(worker.commandSkill(CLEANUP.id(), worker));
		when(level.getEntity(id)).thenReturn(worker);
		data.remove(id);
		assertFalse(ConductorOrders.assigned(worker));
		assertFalse(worker.commandSkill(CLEANUP.id(), worker));
		when(worker.challenge()).thenReturn(UUID.randomUUID());
		assertFalse(data.join(worker, team));
	}

	@Test void pendingCleanupReattachesWithoutReplayingAOneShotOrBypassingStun() {
		data.detach(worker, false);
		when(level.getEntity(id)).thenReturn(null);
		data.update(id, state -> state.command(OrderType.CLEANUP, null, Vec3.ZERO));
		assertNull(data.current(worker));
		assertEquals(OrderType.CLEANUP, data.unit(id).order());
		when(level.getEntity(id)).thenReturn(worker);
		data.attach(worker);
		var current = data.current(worker);
		assertEquals(OrderType.CLEANUP, current.order());
		assertTrue(current.commandedSkill().isEmpty());
		var goal = new SweeperCleanup(worker);
		assertTrue(goal.canUse());
		goal.start();
		var ticket = focus();
		var stun = new MobEffectInstance(Stun.EFFECT, 10, 2);
		when(worker.getEffect(Stun.EFFECT)).thenReturn(stun);
		assertFalse(goal.canContinueToUse());
		goal.stop();
		var denied = cast(ticket, REASSEMBLE, Control.EMPTY);
		assertEquals(-2, denied.action());
		assertTrue(denied.skills().isEmpty());
		assertFalse(worker.commandSkill(REASSEMBLE.id(), worker));
		assertEquals(current, data.current(worker));
	}
}
