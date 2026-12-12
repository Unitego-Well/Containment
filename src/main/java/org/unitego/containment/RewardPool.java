package org.unitego.containment;

import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import org.unitego.seedoflight.api.containment.WorkReward;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

final class RewardPool<T> {
	private record Choice<T>(T value, int weight) {}

	private final WorkReward rule;
	private final List<Choice<T>> choices;
	private final int total;

	RewardPool(WorkReward rule, Function<WorkReward.Entry, Optional<T>> resolve) {
		this.rule = rule;
		choices = rule.rewards().stream().flatMap(entry -> resolve.apply(entry)
				.map(value -> new Choice<>(value, entry.weight())).stream()).toList();
		total = choices.stream().mapToInt(Choice::weight).sum();
	}

	Optional<T> draw(Identifier workType, double positiveRatio, RandomSource random) {
		if (total == 0 || rule.chance() == 0 || positiveRatio < rule.minimumPositiveRatio()
				|| rule.workType().isPresent() && !rule.workType().get().equals(workType)
				|| random.nextDouble() >= rule.chance()) {
			return Optional.empty();
		}
		int ticket = random.nextInt(total);
		for (var choice : choices) {
			ticket -= choice.weight();
			if (ticket < 0) return Optional.of(choice.value());
		}
		throw new IllegalStateException("Invalid reward weight for " + rule.species());
	}
}
