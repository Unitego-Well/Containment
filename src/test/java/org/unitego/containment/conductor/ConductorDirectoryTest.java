package org.unitego.containment.conductor;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ConductorDirectoryTest {
	@Test
	void emptyDeltaReusesDirectoryAndRemovalsStillPrecedeReplacements() {
		var team = new ConductorData.Team("blue", Set.of(), false, 1);
		var info = new ConductorData.MemberInfo("unit", "one", new ConductorData.Position(1, 2, 3));
		var before = new ConductorDirectory(Map.of("blue", team), Map.of(), Map.of("unit", info));
		assertSame(before, before.merge(before.changesFrom(before), List.of(), List.of()));

		var updated = team.withColor(2);
		var changes = new ConductorDirectory(Map.of("blue", updated), Map.of(), Map.of());
		var next = before.merge(changes, List.of("blue"), List.of("unit"));
		assertEquals(updated, next.team("blue"));
		assertTrue(next.memberInfo().isEmpty());
		assertEquals(info, before.memberInfo().get("unit"));
		assertEquals(team, before.team("blue"));
	}

	@Test
	void ticketPolicyDoesNotResolveCombatFactions() {
		var saved = JsonParser.parseString("""
				{"team_controls":{"on":{"force_load":true,"color":1},"off":{"force_load":false,"color":2}},"members":{}}
				""");
		var data = ConductorData.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
		assertTrue(data.forceLoadsChunks("on"));
		assertFalse(data.forceLoadsChunks("off"));
		assertFalse(data.forceLoadsChunks("unknown"));
	}
}
