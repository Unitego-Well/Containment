package org.unitego.containment;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.containment.GatherWorkRewardsEvent;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.WorkReward;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RewardRulesTest {
	private static final Identifier SPECIES = Identifier.parse("example:creature");
	private static final Identifier RULE = Identifier.parse("example:gift");
	private static final Identifier TYPE = Identifier.parse("example:attachment");
	private static final Identifier ABSENT = Identifier.parse("optional:missing");
	private static final Identifier MATERIAL = Identifier.parse("minecraft:iron_ingot");

	private static WorkReward reward(double chance) {
		return new WorkReward(SPECIES, Optional.of(TYPE), 0.5, chance, List.of(
				new WorkReward.Entry(ABSENT, 1, 1000), new WorkReward.Entry(RULE, 2, 1)));
	}

	@Test
	void missingEntriesAreRemovedBeforeDrawingAndThresholdIsInclusive() {
		var pool = new RewardPool<>(reward(1), entry -> entry.item().equals(ABSENT) ? Optional.empty() : Optional.of(entry));
		var random = RandomSource.create(13);
		assertTrue(pool.draw(TYPE, 0.49, random).isEmpty());
		assertTrue(pool.draw(RULE, 1, random).isEmpty());
		assertEquals(new WorkReward.Entry(RULE, 2, 1), pool.draw(TYPE, 0.5, random).orElseThrow());
	}

	@Test
	void allMissingOrDisabledRulesConsumeNoRandomNumbers() {
		var random = RandomSource.create(42);
		var absent = new RewardPool<>(reward(1), entry -> Optional.empty());
		var disabled = new RewardPool<>(reward(0), Optional::of);
		assertTrue(absent.draw(TYPE, 1, random).isEmpty());
		assertTrue(disabled.draw(TYPE, 1, random).isEmpty());
		assertEquals(RandomSource.create(42).nextLong(), random.nextLong());
	}

	@Test
	void invalidWeightsAndNonFiniteNumbersAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> reward(Double.NaN));
		assertThrows(IllegalArgumentException.class, () -> new WorkReward.Entry(RULE, 1, 0));
		assertThrows(IllegalArgumentException.class, () -> new WorkReward(SPECIES, Optional.empty(), 0, 1,
				List.of(new WorkReward.Entry(RULE, 1, Integer.MAX_VALUE), new WorkReward.Entry(MATERIAL, 1, 1))));
	}

	@Test
	void reloadCanDisableAJavaCallbackWithoutMutatingThePreviousSnapshot() {
		var gather = new GatherWorkRewardsEvent();
		var grants = new AtomicInteger();
		gather.register(RULE, SPECIES, (context, output) -> grants.incrementAndGet());
		var rewards = new WorkRewards(id -> Optional.empty());
		var previous = rewards.compile(gather, Map.of());
		var reloaded = rewards.compile(gather, Map.of(RULE, reward(0)));
		assertTrue(reloaded.isEmpty());
		previous.get(SPECIES).getFirst().grant(null, stack -> fail());
		assertEquals(1, grants.get());
		assertThrows(IllegalArgumentException.class, () -> gather.register(RULE, reward(1)));
	}

	@Test
	void missingOutputOrMaterialAndDisabledRecipesStayHidden() {
		var recipe = new ResearchBlueprint(SPECIES, RULE, 8, List.of(new ResearchBlueprint.Material(MATERIAL, 2)),
				Optional.empty(), true);
		var defaults = Map.of(RULE, recipe);
		assertTrue(Blueprints.compile(defaults, Map.of(), RULE::equals).isEmpty());
		assertTrue(Blueprints.compile(defaults, Map.of(), MATERIAL::equals).isEmpty());
		var disabled = new ResearchBlueprint(SPECIES, RULE, 8, List.of(), Optional.empty(), false);
		assertTrue(Blueprints.compile(defaults, Map.of(RULE, disabled), id -> true).isEmpty());
		assertEquals(recipe, Blueprints.compile(defaults, Map.of(), id -> true).get(SPECIES).get(RULE));
	}

	@Test
	void packOverridesPriceAndUnlockStageAndRemovalRestoresDefault() {
		var defaults = Map.of(RULE, new ResearchBlueprint(SPECIES, RULE, 10, List.of(), Optional.empty(), true));
		var json = JsonParser.parseString("""
				{"abnormality":"example:creature", "output":"example:gift", "energy":24,
				 "stage":"example:stage", "ingredients":[{"item":"minecraft:iron_ingot", "count":2}]}
				""");
		var override = ResearchBlueprint.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
		var result = Blueprints.compile(defaults, Map.of(RULE, override), id -> true).get(SPECIES).get(RULE);
		assertEquals(24, result.energy());
		assertEquals(Identifier.parse("example:stage"), result.stage().orElseThrow());
		assertEquals(2, result.ingredients().getFirst().count());
		assertEquals(10, Blueprints.compile(defaults, Map.of(), id -> true).get(SPECIES).get(RULE).energy());
	}
}
