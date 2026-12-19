package org.unitego.containment;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.unitego.containment.ConductorPanel.Command;
import org.unitego.containment.ConductorPanel.Control;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.lobecorp.integration.HeadlessTestServer;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.Remains;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

@Tag("headless-game")
@Timeout(180)
class SweeperWorkWorldTest {
	private static final BlockPos SITE = new BlockPos(6, 73, 6);
	private static final Vec3 CENTER = Vec3.atBottomCenterOf(SITE);
	private static final Offer SWEEP = new Offer(Identifier.parse("lobecorp:sweeper_sweep"), false, 0);
	private static final Offer REASSEMBLE = new Offer(Identifier.parse("lobecorp:sweeper_reassemble"), false, 0);
	private final GameProfile supervisor = new GameProfile(UUID.randomUUID(), "Supervisor");
	private final String team = "supervisor/" + supervisor.id();

	private static Sweeper recruit(ServerLevel level, String team, int offset) {
		var worker = assertInstanceOf(Sweeper.class, Sweeper.TYPE.get().create(level, EntitySpawnReason.COMMAND));
		worker.setPos(CENTER.add(offset, 0, 0));
		worker.setNoGravity(true);
		assertTrue(level.addFreshEntity(worker));
		var data = ConductorData.get(level.getServer());
		data.putTeam(team);
		assertTrue(data.join(worker, team));
		return worker;
	}

	private static Control cast(ConductorPanel panel, ServerPlayer actor, Control ticket, UUID worker, Offer skill) {
		var reply = panel.control(actor, new Control(ticket.token(), Control.SKILL, Control.EMPTY, SITE, List.of(worker), List.of(skill)));
		assertNotNull(reply);
		assertEquals(-1, reply.action());
		return reply;
	}

	@Test void workSurvivesReloadAndOnlyTheRescuingSquadReceivesTheRevivedMember(@TempDir Path directory) throws Exception {
		UUID original;
		UUID rescuer;
		UUID remains;
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(SITE);
			var level = server.overworld();
			var data = ConductorData.get(server);
			var victim = recruit(level, "former", 0);
			original = victim.getUUID();
			assertTrue(data.update(victim, state -> state.command(OrderType.MOVE, null, CENTER.add(4, 0, 0))));
			victim.remove(Entity.RemovalReason.KILLED);
			assertNull(data.unit(original));
			var body = level.getEntitiesOfClass(Remains.class, victim.getBoundingBox().inflate(2)).getFirst();
			body.setNoGravity(true);
			remains = body.getUUID();
			var worker = recruit(level, team, -1);
			worker.setBiomass(5);
			rescuer = worker.getUUID();
			var item = new ItemEntity(level, worker.getX(), worker.getY(), worker.getZ(), new ItemStack(Items.STONE, 2));
			item.setDeltaMovement(Vec3.ZERO);
			item.setNoGravity(true);
			assertTrue(level.addFreshEntity(item));
			var actor = new FakePlayer(level, supervisor) {
				@Override public PermissionSet permissions() { return PermissionSet.ALL_PERMISSIONS; }
			};
			actor.setPos(CENTER.add(0, 0, 4));
			var panel = new ConductorPanel();
			var ticket = panel.control(actor, new Control(Control.EMPTY, -1, Control.EMPTY, SITE, List.of(rescuer)));
			assertEquals(List.of(SWEEP, REASSEMBLE), ticket.skills());
			server.tick(1);
			var first = cast(panel, actor, ticket, rescuer, SWEEP);
			server.tick(9);
			assertEquals(2, item.getItem().getCount());
			var moved = panel.control(actor, new Control(first.token(), Command.MOVE.ordinal(), Control.EMPTY, SITE.east(3), List.of(rescuer)));
			assertEquals(-1, moved.action());
			assertEquals(OrderType.MOVE, data.unit(rescuer).order());
			assertEquals(15, EntitySkillCooldownClock.remaining(worker, SWEEP.id()));
			assertEquals(15, EntitySkillCooldownClock.remaining(worker, REASSEMBLE.id()));
			server.tick(25);
			assertEquals(2, item.getItem().getCount());
			worker.setPos(CENTER.add(-1, 0, 0));
			var resumed = cast(panel, actor, moved, rescuer, SWEEP);
			server.tick(40);
			assertTrue(item.isRemoved());
			assertEquals(5.8F, worker.biomass(), 0.0001F);
			assertEquals(body.getMaxHealth(), body.getHealth());
			assertEquals(OrderType.NONE, data.unit(rescuer).order());
			worker.setBiomass(5);
			cast(panel, actor, resumed, rescuer, REASSEMBLE);
			assertEquals(OrderType.REASSEMBLE, data.unit(rescuer).order());
		}
		try (var server = HeadlessTestServer.start(directory)) {
			server.loadTickingChunk(SITE);
			var level = server.overworld();
			var data = ConductorData.get(server);
			var worker = assertInstanceOf(Sweeper.class, level.getEntity(rescuer));
			var body = assertInstanceOf(Remains.class, level.getEntity(remains));
			assertEquals(OrderType.REASSEMBLE, data.current(worker).order());
			server.tick(6);
			assertEquals(body.getMaxHealth(), body.getHealth());
			var rival = recruit(level, "other", 1);
			rival.setBiomass(5);
			assertTrue(rival.commandSkill(REASSEMBLE.id(), rival));
			Consumer<EntityJoinLevelEvent> reject = event -> {
				if (!original.equals(event.getEntity().getUUID())) return;
				assertFalse(ConductorOrders.assigned(assertInstanceOf(Sweeper.class, event.getEntity())));
				event.setCanceled(true);
			};
			NeoForge.EVENT_BUS.addListener(reject);
			try {
				server.tick(32);
			} finally {
				NeoForge.EVENT_BUS.unregister(reject);
			}
			assertNull(level.getEntity(original));
			assertNull(data.unit(original));
			assertTrue(body.isAlive());
			assertEquals(12.5F, body.getHealth());
			assertEquals(5F, worker.biomass());
			assertEquals(5F, rival.biomass());
			assertEquals(OrderType.NONE, data.unit(rival.getUUID()).order());
			assertEquals(OrderType.REASSEMBLE, data.unit(rescuer).order());
			server.tick(40);
			var revived = assertInstanceOf(Sweeper.class, level.getEntity(original));
			assertTrue(body.isRemoved());
			assertTrue(ConductorOrders.assigned(revived));
			assertEquals(team, data.current(revived).team());
			assertEquals(OrderType.NONE, data.unit(original).order());
			assertEquals(CENTER, data.unit(original).origin().vector());
			assertTrue(data.allied(original, rescuer));
			assertEquals(2.5F, revived.getHealth());
			assertEquals(2.5F, worker.biomass());
			assertEquals(5F, rival.biomass());
			assertEquals(OrderType.NONE, data.unit(rescuer).order());
			assertEquals(3, level.getEntitiesOfClass(Sweeper.class, revived.getBoundingBox().inflate(5)).size());
		}
	}
}
