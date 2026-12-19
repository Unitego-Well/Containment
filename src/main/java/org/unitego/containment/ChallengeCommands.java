package org.unitego.containment;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;

final class ChallengeCommands {
	private ChallengeCommands() {}

	static void register(RegisterCommandsEvent event) {
		event.getDispatcher().register(Commands.literal("lobecorp")
				.then(queries("encounter", ChallengeCommands::encounterStats))
				.then(queries("horde", ChallengeCommands::hordeStats)));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> queries(String name, Command<CommandSourceStack> stats) {
		return Commands.literal(name)
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("list").executes(ChallengeCommands::list))
				.then(Commands.literal("stats").executes(stats));
	}

	private static int list(CommandContext<CommandSourceStack> context) {
		var source = context.getSource();
		var active = Challenges.active(source.getServer());
		if (active.isEmpty()) {
			source.sendSuccess(() -> Component.translatable("commands.containment.challenge.empty"), false);
		}
		for (var event : active) {
			source.sendSuccess(() -> Component.translatable("commands.containment.challenge.entry",
					event.id().toString(), event.mode().id.toString(), event.elapsed()), false);
		}
		return active.size();
	}

	private static int encounterStats(CommandContext<CommandSourceStack> context) {
		var source = context.getSource();
		var active = Challenges.active(source.getServer());
		source.sendSuccess(() -> Component.translatable("commands.containment.encounter.stats", active.size()), false);
		return 1;
	}

	private static int hordeStats(CommandContext<CommandSourceStack> context) {
		var source = context.getSource();
		var active = Challenges.active(source.getServer());
		long cleanups = active.stream().filter(event -> event.mode() == Mode.ORDEAL).count();
		source.sendSuccess(() -> Component.translatable("commands.containment.horde.stats",
				active.size(), cleanups), false);
		return 1;
	}
}
