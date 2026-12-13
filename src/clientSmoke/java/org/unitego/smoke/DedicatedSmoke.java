package org.unitego.smoke;

import com.mojang.logging.LogUtils;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.unitego.containment.Employee;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.seedoflight.api.containment.FacilityService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

@Mod(value = "containment_smoke", dist = Dist.DEDICATED_SERVER)
public final class DedicatedSmoke {
	private static final Logger LOGGER = LogUtils.getLogger();
	private final int port = Integer.getInteger("containment.peerPort", -1);
	private boolean ready;
	private boolean assigned;

	public DedicatedSmoke() throws IOException {
		var properties = new Properties();
		try (var input = Files.newInputStream(Path.of("server.properties"))) {
			properties.load(input);
		}
		if (!"Host".equals(System.getProperty("containment.peerRole")) || port < 1024
				|| !Path.of("").toRealPath().equals(Path.of(System.getProperty("containment.smokeDir")).toRealPath())
				|| !"127.0.0.1".equals(properties.getProperty("server-ip"))
				|| !Integer.toString(port).equals(properties.getProperty("server-port"))) {
			throw new IllegalStateException("Unexpected smoke server configuration");
		}
		NeoForge.EVENT_BUS.addListener(this::tick);
	}

	private void tick(ServerTickEvent.Post event) {
		var server = event.getServer();
		var players = server.getPlayerList();
		if (!ready) {
			if (!server.isDedicatedServer() || !"127.0.0.1".equals(server.getLocalIp()) || server.getPort() != port
					|| ModList.get().isLoaded("lobecorp")) throw new IllegalStateException("Unexpected host");
			for (var mod : List.of("ego_abnormalities", "ego_equipment", "ego_curios", "curios", "geckolib")) {
				if (ModList.get().isLoaded(mod) != Boolean.getBoolean("containment.peerFull")) {
					throw new IllegalStateException("Unexpected mod set: " + mod);
				}
			}
			ready = true;
			LOGGER.info("PEERS listening 127.0.0.1:{} pid={}", port, ProcessHandle.current().pid());
		}
		if (server.getTickCount() > 4800) throw new IllegalStateException("Peer timeout");
		if (assigned) {
			if (players.getPlayers().isEmpty()) {
				LOGGER.info("PEERS both disconnected");
				server.halt(false);
			}
			return;
		}
		var first = players.getPlayerByName("PeerOne");
		var second = players.getPlayerByName("PeerTwo");
		if (first == null || second == null || first.tickCount < 40 || second.tickCount < 40) return;
		if (first.distanceToSqr(second) > 48 * 48 || first.getUUID().equals(second.getUUID())) {
			throw new IllegalStateException("Expected distinct nearby supervisors");
		}
		var service = FacilityService.find(server).orElseThrow();
		assign(service, first, second);
		assign(service, second, first);
		assigned = true;
		LOGGER.info("PEERS two supervisors, foreign shifts rejected, own shifts started");
	}

	private static void assign(FacilityService service, ServerPlayer owner, ServerPlayer visitor) {
		var facility = service.create(owner);
		if (service.beginShift(visitor, facility, 1) || !service.beginShift(owner, facility, 10)
				|| service.terminateShift(visitor, facility, 0)) throw new IllegalStateException("Shift access failure");
		var level = owner.level();
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.parse("lobecorp:facility_employee")).orElseThrow();
		var employee = (Employee) type.create(level, EntitySpawnReason.COMMAND);
		var reporter = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(reporter, level.registryAccess());
		employee.saveWithoutId(output);
		var tag = output.buildResult();
		tag.store("supervisor", UUIDUtil.CODEC, owner.getUUID());
		tag.store("facility", UUIDUtil.CODEC, facility);
		employee.load(TagValueInput.create(reporter, level.registryAccess(), tag));
		employee.setUUID(UUID.nameUUIDFromBytes(("employee/" + owner.getUUID()).getBytes(StandardCharsets.UTF_8)));
		employee.setPos(owner.position());
		var data = ConductorData.get(level.getServer());
		var team = "supervisor/" + owner.getUUID();
		data.putTeam(team);
		if (!reporter.isEmpty() || !employee.serves(owner.getUUID(), facility) || !level.addFreshEntity(employee)
				|| !data.join(employee, team)) throw new IllegalStateException("Employee setup failed");
	}
}
