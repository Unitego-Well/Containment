package org.unitego.containment;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.unitego.containment.ConductorPanel.Command;
import org.unitego.containment.ConductorPanel.Control;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.MoveResult;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.containment.conductor.ConductorUnitData;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConductorPanelTest {
	private static final DeferredHolder<AttachmentType<?>, AttachmentType<ConductorUnitData>> UNIT =
			DeferredHolder.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Identifier.parse("lobecorp:conductor_control_unit"));
	private static final BlockPos POINT = new BlockPos(5, 1, 3);
	private static final Vec3 SURFACE = Vec3.atBottomCenterOf(POINT).add(0, -0.5, 0);
	private static final Offer GROUND = new Offer(Identifier.parse("example:meteor"), true, 0);
	private final MinecraftServer server = mock(MinecraftServer.class);
	private final ServerLevel level = mock(ServerLevel.class);
	private final ServerLevel other = mock(ServerLevel.class);
	private final CombatRelations relations = mock(CombatRelations.class);
	private final ConductorPanel panel = new ConductorPanel();
	private final ConductorData data = new ConductorData();
	private final Map<UUID, Mob> visible = new HashMap<>();
	private final UUID id = UUID.randomUUID();
	private MockedStatic<CombatRelations> resolver;
	private ServerPlayer owner;
	private Mob member;
	private int now;

	@BeforeEach
	void setup() {
		resolver = mockStatic(CombatRelations.class);
		resolver.when(() -> CombatRelations.get(server)).thenReturn(relations);
		var storage = mock(SavedDataStorage.class);
		var border = mock(WorldBorder.class);
		doReturn(data).when(storage).computeIfAbsent(any());
		doReturn(true).when(server).isSameThread();
		doReturn(level).when(server).overworld();
		doReturn(List.of(level, other)).when(server).getAllLevels();
		when(server.getTickCount()).thenAnswer(call -> now);
		when(level.getServer()).thenReturn(server);
		when(level.getDataStorage()).thenReturn(storage);
		when(level.dimension()).thenReturn(Level.OVERWORLD);
		when(other.getServer()).thenReturn(server);
		when(other.dimension()).thenReturn(Level.NETHER);
		when(level.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
		when(level.getEntity(any(UUID.class))).thenAnswer(call -> visible.get(call.getArgument(0)));
		when(level.getEntitiesOfClass(eq(Mob.class), any(), any())).thenAnswer(call -> {
			Predicate<Mob> matches = call.getArgument(2);
			return visible.values().stream().filter(matches).toList();
		});
		owner = supervisor(UUID.randomUUID());
		member = mob(id, level, Vec3.ZERO, null);
		visible.put(id, member);
		assertSame(data, ConductorData.get(server));
	}

	@AfterEach
	void close() { resolver.close(); }

	private ServerPlayer supervisor(UUID uuid) {
		var actor = mock(ServerPlayer.class);
		when(actor.getUUID()).thenReturn(uuid);
		when(actor.level()).thenReturn(level);
		when(actor.position()).thenReturn(Vec3.ZERO);
		when(actor.getBoundingBox()).thenReturn(new AABB(BlockPos.ZERO));
		when(actor.permissions()).thenReturn(PermissionSet.ALL_PERMISSIONS);
		when(actor.hasLineOfSight(any(Mob.class))).thenReturn(true);
		return actor;
	}

	private Mob mob(UUID uuid, ServerLevel world, Vec3 position, ConductorUnitData initial) {
		var mob = mock(Mob.class, withSettings().extraInterfaces(CommandSkills.class));
		var attachment = new AtomicReference<>(initial);
		var navigation = mock(PathNavigation.class);
		when(mob.getUUID()).thenReturn(uuid);
		when(mob.level()).thenReturn(world);
		when(mob.isAlive()).thenReturn(true);
		when(mob.position()).thenReturn(position);
		when(mob.chunkPosition()).thenReturn(ChunkPos.containing(BlockPos.containing(position)));
		when(mob.getNavigation()).thenReturn(navigation);
		when(mob.getDisplayName()).thenReturn(Component.literal("unit"));
		doReturn(EntityType.COW).when(mob).getType();
		when(mob.hasData(UNIT)).thenAnswer(call -> attachment.get() != null);
		when(mob.getData(UNIT)).thenAnswer(call -> attachment.updateAndGet(state -> state == null ? new ConductorUnitData() : state));
		when(mob.removeData(UNIT)).thenAnswer(call -> attachment.getAndSet(null));
		return mob;
	}

	private Control roster(ServerPlayer actor) {
		return panel.control(actor, new Control(Control.EMPTY, -1, Control.EMPTY, BlockPos.ZERO, List.of()));
	}

	private Control order(Control ticket, Command command) {
		return new Control(ticket.token(), command.ordinal(), id, POINT, List.of());
	}

	private Control join() {
		var ticket = roster(owner);
		now++;
		var joined = panel.control(owner, order(ticket, Command.JOIN));
		assertEquals(-1, joined.action());
		assertEquals(List.of(id), joined.selection());
		return joined;
	}

	@Test
	void twoSupervisorsCompeteInOneServerTickAndOnlyTheWinnerCanCommandOrRelease() {
		var visitor = supervisor(UUID.randomUUID());
		var competing = roster(visitor);
		data.putTeam("visitor");
		doAnswer(call -> {
			assertFalse(data.join(member, "visitor"));
			return null;
		}).doNothing().when(member).setTarget(null);
		var accepted = join();
		var rejected = panel.control(visitor, order(competing, Command.JOIN));
		assertEquals(-2, rejected.action());
		assertTrue(rejected.selection().isEmpty());
		var team = "supervisor/" + owner.getUUID();
		assertEquals(team, data.unit(id).team());
		verify(relations).assign(id, "conductor/" + team, "conductor/" + team);
		assertFalse(data.join(member, "visitor"));
		now++;
		assertNull(panel.control(visitor, order(accepted, Command.RELEASE)));
		assertEquals(-2, panel.control(visitor, order(rejected, Command.RELEASE)).action());
		var moved = panel.control(owner, order(accepted, Command.MOVE));
		assertEquals(-1, moved.action());
		assertEquals(OrderType.MOVE, data.unit(id).order());
		assertEquals(Vec3.atBottomCenterOf(POINT), member.getData(UNIT).destination);
		now++;
		assertEquals(-1, panel.control(owner, order(moved, Command.RELEASE)).action());
		assertFalse(ConductorOrders.assigned(member));
		assertNull(data.unit(id));
		verify(relations).remove(id);
	}

	@Test
	void duplicateJoinEventCannotReplaceAnActiveMemberInTheSameWorld() {
		join();
		var state = new ConductorUnitData();
		state.read(data.unit(id));
		data.putTeam("second");
		state.team = "second";
		var duplicate = mob(id, level, Vec3.ZERO, state);
		data.attach(duplicate);
		data.detach(duplicate, true);
		assertEquals("supervisor/" + owner.getUUID(), data.unit(id).team());
		assertFalse(data.update(duplicate, order -> order.command(OrderType.NONE, null, Vec3.ZERO)));
		verify(relations, never()).remove(id);
	}

	@Test
	void stalePacketsAndDialogClicksCannotReplaceAnActiveCameraTicket() {
		var joined = join();
		now += 5;
		var active = roster(owner);
		now++;
		assertNull(panel.control(owner, order(joined, Command.RELEASE)));
		var dialog = new CompoundTag();
		dialog.putString("token", active.token().toString());
		dialog.putInt("choice", 0);
		assertFalse(panel.submit(owner, dialog));
		assertNull(panel.control(supervisor(owner.getUUID()), order(active, Command.RELEASE)));
		now += 598;
		var moved = panel.control(owner, order(active, Command.MOVE));
		assertEquals(-1, moved.action());
		now += 600;
		assertNull(panel.control(owner, order(moved, Command.RELEASE)));
		assertEquals(OrderType.MOVE, data.unit(id).order());
		var ticket = roster(owner);
		now++;
		when(owner.level()).thenReturn(other);
		assertNull(panel.control(owner, order(ticket, Command.RELEASE)));
		when(owner.level()).thenReturn(level);
		assertNull(panel.control(owner, order(ticket, Command.RELEASE)));
		assertTrue(ConductorOrders.assigned(member));
	}

	@Test
	void skillChecksLiveCooldownThenClearsMovementBeforeTheCallbackAndBlocksReentry() {
		var joined = join();
		now++;
		var moved = panel.control(owner, order(joined, Command.MOVE));
		var skill = new Offer(Identifier.parse("example:shield"), false, 0);
		var provider = (CommandSkills) member;
		when(provider.commandSkills()).thenReturn(List.of(new Offer(skill.id(), false, 1)));
		var selection = List.of(id);
		now++;
		var rejected = panel.control(owner, new Control(moved.token(), Control.SKILL, Control.EMPTY, POINT, selection, List.of(skill)));
		assertEquals(-2, rejected.action());
		assertEquals(OrderType.MOVE, data.unit(id).order());
		verify(provider, never()).commandSkill(any(), any());
		when(provider.commandSkills()).thenReturn(List.of(skill));
		var request = new Control(rejected.token(), Control.SKILL, Control.EMPTY, POINT, selection, List.of(skill));
		clearInvocations(member.getNavigation());
		when(provider.commandSkill(skill.id(), member)).thenAnswer(call -> {
			assertEquals(OrderType.NONE, data.unit(id).order());
			verify(member.getNavigation()).stop();
			assertNull(panel.control(owner, request));
			assertNull(roster(owner));
			return true;
		});
		now++;
		var response = panel.control(owner, request);
		assertEquals(-1, response.action());
		now++;
		assertNull(panel.control(owner, request));
		assertEquals(-1, panel.control(owner, order(response, Command.RELEASE)).action());
		verify(provider).commandSkill(skill.id(), member);
	}

	@Test
	void rejectedSkillRestoresThePreviousOrderAfterTheProviderDeclines() {
		var joined = join();
		now++;
		var moved = panel.control(owner, order(joined, Command.MOVE));
		var before = data.unit(id);
		var skill = new Offer(Identifier.parse("example:decline"), false, 0);
		var provider = (CommandSkills) member;
		when(provider.commandSkills()).thenReturn(List.of(skill));
		when(provider.commandSkill(skill.id(), member)).thenReturn(false);
		now++;
		var request = new Control(moved.token(), Control.SKILL, Control.EMPTY, POINT, List.of(id), List.of(skill));
		assertEquals(-2, panel.control(owner, request).action());
		assertEquals(before, data.unit(id));
		verify(provider).commandSkill(skill.id(), member);
	}

	private CommandSkills groundProvider() {
		var provider = (CommandSkills) member;
		when(provider.commandSkills()).thenReturn(List.of(GROUND));
		when(provider.commandPositionRange(GROUND.id())).thenReturn(20D);
		when(owner.getEyePosition()).thenReturn(new Vec3(0, 1.6, 0));
		when(member.getEyePosition()).thenReturn(new Vec3(0, 2, 0));
		when(level.hasChunksAt(any(BlockPos.class), any(BlockPos.class))).thenReturn(true);
		when(level.clip(any(ClipContext.class))).thenAnswer(call -> {
			ClipContext ray = call.getArgument(0);
			if (ray.getFrom().equals(POINT.getCenter())) {
				assertEquals(Vec3.atBottomCenterOf(POINT.below()), ray.getTo());
				return new BlockHitResult(SURFACE, Direction.UP, POINT.below(), false);
			}
			return BlockHitResult.miss(ray.getTo(), Direction.UP, POINT);
		});
		return provider;
	}

	private Control groundRequest(Control ticket) {
		return new Control(ticket.token(), Control.SKILL_AT, Control.EMPTY, POINT, List.of(id), List.of(GROUND));
	}

	@Test
	void groundOrderUsesTheLiveSelectionAndServerSurfaceAndConsumesItsTicketOnce() {
		var provider = groundProvider();
		join();
		now += 5;
		var ticket = panel.control(owner, new Control(Control.EMPTY, -1, Control.EMPTY, BlockPos.ZERO, List.of(id)));
		assertEquals(id, ticket.target());
		assertEquals(List.of(GROUND), ticket.skills());
		var request = groundRequest(ticket);
		var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
		try {
			Control.CODEC.encode(buffer, request);
			var decoded = Control.CODEC.decode(buffer);
			assertEquals(request, decoded);
			assertFalse(buffer.isReadable());
			when(provider.commandSkillAt(GROUND.id(), SURFACE)).thenReturn(true);
			now++;
			assertNull(panel.control(supervisor(UUID.randomUUID()), decoded));
			assertEquals(-1, panel.control(owner, decoded).action());
			now++;
			assertNull(panel.control(owner, decoded));
			verify(provider).commandSkillAt(GROUND.id(), SURFACE);
			verify(provider, never()).commandSkill(any(), any());
		} finally {
			buffer.release();
		}
	}

	@Test
	void groundOrdersRejectForgedTargetsUnsupportedSkillsAndStaleOffersBeforeStopping() {
		var provider = groundProvider();
		var joined = join();
		now++;
		var ticket = panel.control(owner, order(joined, Command.MOVE));
		var before = data.unit(id);
		clearInvocations(member.getNavigation());
		var entityOnly = new Offer(Identifier.parse("example:mark"), true, 0);
		when(provider.commandSkills()).thenReturn(List.of(GROUND, entityOnly));
		now++;
		var mixed = new Control(ticket.token(), Control.SKILL_AT, UUID.randomUUID(), POINT, List.of(id), List.of(GROUND));
		ticket = panel.control(owner, mixed);
		assertEquals(-2, ticket.action());
		now++;
		var unsupported = new Control(ticket.token(), Control.SKILL_AT, Control.EMPTY, POINT, List.of(id), List.of(entityOnly));
		ticket = panel.control(owner, unsupported);
		assertEquals(-2, ticket.action());
		now++;
		var missing = new Control(ticket.token(), Control.SKILL, Control.EMPTY, POINT, List.of(id), List.of(GROUND));
		ticket = panel.control(owner, missing);
		assertEquals(-2, ticket.action());
		when(provider.commandSkills()).thenReturn(List.of(new Offer(GROUND.id(), false, 0)));
		now++;
		ticket = panel.control(owner, groundRequest(ticket));
		assertEquals(-2, ticket.action());
		when(provider.commandSkills()).thenReturn(List.of(new Offer(GROUND.id(), true, 1)));
		now++;
		assertEquals(-2, panel.control(owner, groundRequest(ticket)).action());
		assertEquals(before, data.unit(id));
		verify(member.getNavigation(), never()).stop();
		verify(provider, never()).commandSkillAt(any(), any());
		verify(provider, never()).commandSkill(any(), any());
	}

	@Test
	void groundOrderRejectsALiveMemberReassignedAfterTheRosterWasSent() {
		var provider = groundProvider();
		var request = groundRequest(join());
		var visitor = "supervisor/" + UUID.randomUUID();
		data.putTeam(visitor);
		assertTrue(data.update(member, state -> state.team = visitor));
		now++;
		var reply = panel.control(owner, request);
		assertEquals(-2, reply.action());
		assertTrue(reply.selection().isEmpty());
		assertTrue(reply.skills().isEmpty());
		assertEquals(visitor, data.unit(id).team());
		verify(provider, never()).commandSkillAt(any(), any());
	}

	@Test
	void groundOrderRequiresBothSightLinesLoadedTerrainAndBothRanges() {
		var provider = groundProvider();
		var request = groundRequest(join());
		when(level.isLoaded(POINT)).thenReturn(false, true);
		assertFalse(ConductorPanel.cast(owner, request));
		verify(level, never()).clip(any(ClipContext.class));
		when(level.getWorldBorder().isWithinBounds(POINT)).thenReturn(false, true);
		assertFalse(ConductorPanel.cast(owner, request));
		when(level.isOutsideBuildHeight(POINT)).thenReturn(true, false);
		assertFalse(ConductorPanel.cast(owner, request));
		when(level.hasChunksAt(any(BlockPos.class), any(BlockPos.class))).thenReturn(false, true);
		assertFalse(ConductorPanel.cast(owner, request));
		when(owner.position()).thenReturn(SURFACE.add(32.01, 0, 0), Vec3.ZERO);
		assertFalse(ConductorPanel.cast(owner, request));
		when(member.position()).thenReturn(SURFACE.add(0, 20.01, 0), Vec3.ZERO);
		assertFalse(ConductorPanel.cast(owner, request));
		doReturn(BlockHitResult.miss(SURFACE, Direction.UP, POINT)).when(level).clip(
				argThat(ray -> ray.getFrom().equals(POINT.getCenter())));
		assertFalse(ConductorPanel.cast(owner, request));
		verify(provider, never()).commandSkillAt(any(), any());
	}

	@Test
	void groundOrderChecksTheOwnerAndCasterIndependentlyForObstructions() {
		var provider = groundProvider();
		var request = groundRequest(join());
		var ownerEye = owner.getEyePosition();
		var casterEye = member.getEyePosition();
		var blocked = new BlockHitResult(new Vec3(2, 1, 1), Direction.WEST, new BlockPos(2, 1, 1), false);
		var clear = BlockHitResult.miss(SURFACE, Direction.UP, POINT);
		doReturn(blocked, clear).when(level).clip(argThat(ray -> ray.getFrom().equals(ownerEye)));
		assertFalse(ConductorPanel.cast(owner, request));
		doReturn(blocked, clear).when(level).clip(argThat(ray -> ray.getFrom().equals(casterEye)));
		assertFalse(ConductorPanel.cast(owner, request));
		verify(provider, never()).commandSkillAt(any(), any());
		when(provider.commandSkillAt(GROUND.id(), SURFACE)).thenReturn(true);
		assertTrue(ConductorPanel.cast(owner, request));
	}

	@Test
	void rejectedGroundCastRestoresMovementAndOldSessionCannotFollowTheOwnerAcrossWorlds() {
		var provider = groundProvider();
		var joined = join();
		now++;
		var moved = panel.control(owner, order(joined, Command.MOVE));
		var before = data.unit(id);
		var request = groundRequest(moved);
		when(provider.commandSkillAt(GROUND.id(), SURFACE)).thenAnswer(call -> {
			assertEquals(OrderType.NONE, data.unit(id).order());
			assertNull(panel.control(owner, request));
			return false;
		});
		now++;
		var rejected = panel.control(owner, request);
		assertEquals(-2, rejected.action());
		assertEquals(before, data.unit(id));
		assertEquals(Vec3.atBottomCenterOf(POINT), member.getData(UNIT).destination);
		now++;
		assertNull(panel.control(owner, request));
		when(owner.level()).thenReturn(other);
		assertNull(panel.control(owner, groundRequest(rejected)));
		when(owner.level()).thenReturn(level);
		assertNull(panel.control(owner, groundRequest(rejected)));
		verify(provider).commandSkillAt(GROUND.id(), SURFACE);
	}

	@Test
	void changingDimensionKeepsTheTeamAndRebasesReturnWithoutRevivingTheOldRoute() {
		var joined = join();
		now++;
		panel.control(owner, order(joined, Command.MOVE));
		var saved = new ConductorUnitData();
		saved.read(data.unit(id));
		var arrival = new Vec3(40, 75, 8);
		var replacement = mob(id, other, arrival, saved);
		visible.remove(id);
		data.detach(member, false);
		data.attach(replacement);
		data.detach(member, false);
		var unit = data.unit(id);
		assertEquals("supervisor/" + owner.getUUID(), unit.team());
		assertEquals("minecraft:the_nether", unit.dimension());
		assertEquals(OrderType.NONE, unit.order());
		assertEquals(MoveResult.CANCELED, unit.moveResult());
		assertEquals(arrival, unit.origin().vector());
		assertEquals(arrival, data.memberInfo(id).position().vector());
		assertFalse(data.update(member, state -> state.command(OrderType.MOVE, null, Vec3.ZERO)));
		verify(relations, never()).remove(id);
	}

	private Mob enemy() {
		var victim = UUID.randomUUID();
		var target = mob(victim, level, Vec3.atBottomCenterOf(POINT), null);
		visible.put(victim, target);
		when(target.isAttackable()).thenReturn(true);
		when(target.attackable()).thenReturn(true);
		return target;
	}

	@Test
	void rejectionDuringFinalAttackCheckKeepsThePreviousOrderAndReportsFailure() {
		var joined = join();
		now++;
		var moved = panel.control(owner, order(joined, Command.MOVE));
		var before = data.unit(id);
		var target = enemy();
		when(member.canAttack(target)).thenReturn(true, false);
		now++;
		var attack = new Control(moved.token(), Command.ATTACK.ordinal(), target.getUUID(), POINT, List.of(id));
		assertEquals(-2, panel.control(owner, attack).action());
		assertEquals(before, data.unit(id));
		verify(member, never()).setTarget(target);
	}

	@Test
	void attackCannotFollowAFormerTargetIntoAnotherDimensionOrKeepItsOldPath() {
		var joined = join();
		var target = enemy();
		var victim = target.getUUID();
		when(member.canAttack(target)).thenReturn(true);
		now++;
		var attack = new Control(joined.token(), Command.ATTACK.ordinal(), victim, POINT, List.of(id));
		assertEquals(-1, panel.control(owner, attack).action());
		assertEquals(OrderType.ATTACK, data.unit(id).order());
		verify(member).setTarget(target);
		when(target.level()).thenReturn(other);
		assertFalse(data.canTarget(id, target));
		visible.remove(victim);
		var saved = new ConductorUnitData();
		saved.read(data.unit(id));
		data.detach(member, false);
		visible.remove(id);
		assertFalse(data.canTarget(id, target));
		var returning = mob(id, level, Vec3.ZERO, saved);
		data.attach(returning);
		assertEquals(OrderType.NONE, data.unit(id).order());
		assertEquals(MoveResult.CANCELED, data.unit(id).moveResult());
		assertTrue(data.unit(id).target().isEmpty());
		verify(returning).setTarget(null);
		verify(returning.getNavigation()).stop();
	}

	@Test
	void pendingReleaseWinsEvenIfTheReturningMemberIsTemporarilyUncontrollable() {
		join();
		visible.remove(id);
		data.detach(member, false);
		data.remove(id);
		when(member.isNoAi()).thenReturn(true);
		data.attach(member);
		assertFalse(ConductorOrders.assigned(member));
		assertNull(data.unit(id));
		assertNull(data.memberInfo(id));
	}
}
