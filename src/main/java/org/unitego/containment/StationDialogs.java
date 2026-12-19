package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.entity.player.CustomClickActionEvent;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.ChallengeRules.Mode;
import org.unitego.seedoflight.api.containment.FacilityService.Assignment;
import org.unitego.seedoflight.api.containment.FacilityService.Progress;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class StationDialogs {
	private static final Identifier CLICK = Identifier.fromNamespaceAndPath(Containment.ID, "station");
	private static final Identifier UNASSIGNED = Identifier.fromNamespaceAndPath(Containment.ID, "unassigned");
	private final Map<UUID, Session> sessions = new HashMap<>();

	private interface Action {
		boolean run(ServerPlayer actor, FacilityService service, StationNode core, String input);
	}

	private record Choice(Component label, Action action) {}
	private record Session(UUID token, int opened, StationNode.Link station, long revision, StationNode.Link core,
	                       UUID facility, long version, long shiftRevision, List<Choice> choices) {
		boolean expired(int now) { return now - opened >= 600; }
	}

	static Component text(String key, Object... arguments) {
		return Component.translatable("station.containment." + key, arguments);
	}

	static void notify(ServerPlayer actor, String key) { actor.sendSystemMessage(text(key)); }

	void expire(int now) { sessions.values().removeIf(session -> session.expired(now)); }

	static void click(CustomClickActionEvent event) {
		if (!CLICK.equals(event.getIdentifier())) return;
		event.setCanceled(true);
		var actor = event.getPlayer();
		if (actor == null || !(event.getPayload() instanceof CompoundTag tag)) return;
		var server = actor.level().getServer();
		if (!server.isSameThread() || server.getPlayerList().getPlayer(actor.getUUID()) != actor) return;
		var dialogs = WorkPrograms.current(server).dialogs;
		if (!dialogs.submit(actor, tag)) notify(actor, "failed");
	}

	private boolean submit(ServerPlayer actor, CompoundTag payload) {
		var session = sessions.get(actor.getUUID());
		if (session == null || !session.token.toString().equals(payload.getStringOr("token", ""))) return false;
		sessions.remove(actor.getUUID());
		var server = actor.level().getServer();
		int index = payload.getIntOr("choice", -1);
		if (index < 0 || index >= session.choices.size() || session.expired(server.getTickCount())) return false;
		var station = session.station.resolve(actor.level(), actor.getUUID());
		if (station == null || station.version() != session.revision) return false;
		var core = station.core(actor);
		if (core == null || !core.link().equals(session.core) || core.version() != session.version
				|| !session.facility.equals(core.facility())) return false;
		var service = FacilityService.find(server).orElseThrow();
		if (service.progress(actor, core.facility(), species(core)).isEmpty()
				|| FacilityLedger.get(server).shiftRevision(core.facility()) != session.shiftRevision) return false;
		var choice = session.choices.get(index);
		return choice.action.run(actor, service, core, payload.getStringOr("target", ""));
	}

	private static Identifier species(StationNode core) {
		return core.claim() == null ? UNASSIGNED : core.claim().species();
	}

	static void open(ServerPlayer actor, StationNode station) {
		var server = actor.level().getServer();
		var dialogs = WorkPrograms.current(server).dialogs;
		dialogs.sessions.remove(actor.getUUID());
		var core = station.core(actor);
		if (core == null || server.getPlayerList().getPlayer(actor.getUUID()) != actor) {
			notify(actor, "denied");
			return;
		}
		var service = FacilityService.find(server).orElseThrow();
		core.ensureFacility(actor, service);
		var progress = service.progress(actor, core.facility(), species(core));
		if (progress.isEmpty()) {
			notify(actor, "denied");
			return;
		}
		var panel = new StationPanel(station.getBlockPos());
		panel.populate(actor, station.kind(), core, service, progress.get());
		dialogs.show(actor, station, core, panel);
	}

	private void show(ServerPlayer actor, StationNode station, StationNode core, StationPanel panel) {
		var token = UUID.randomUUID();
		var buttons = new ArrayList<ActionButton>();
		for (var choice : panel.choices) {
			var tag = new CompoundTag();
			tag.putString("token", token.toString());
			tag.putInt("choice", buttons.size());
			buttons.add(new ActionButton(new CommonButtonData(choice.label, 240), Optional.of(new CustomAll(CLICK, Optional.of(tag)))));
		}
		var close = new ActionButton(new CommonButtonData(Component.translatable("gui.done"), 150), Optional.empty());
		if (buttons.isEmpty()) buttons.add(close);
		else {
			var server = actor.level().getServer();
			sessions.put(actor.getUUID(), new Session(token, server.getTickCount(), station.link(), station.version(),
					core.link(), core.facility(), core.version(), FacilityLedger.get(server).shiftRevision(core.facility()),
					List.copyOf(panel.choices)));
		}
		var common = new CommonDialogData(station.getBlockState().getBlock().getName(), Optional.empty(), true, false,
				DialogAction.CLOSE, List.of(new PlainMessage(panel.body, 260)), panel.inputs);
		actor.openDialog(Holder.direct(new MultiActionDialog(common, buttons,
				panel.choices.isEmpty() ? Optional.empty() : Optional.of(close), 1)));
	}

	private static final class StationPanel {
		private final BlockPos position;

		StationPanel(BlockPos position) { this.position = position; }
		private final List<Choice> choices = new ArrayList<>();
		private final List<Input> inputs = new ArrayList<>();
		private final MutableComponent body = Component.empty();

		private void line(Component message) { body.append(message).append("\n"); }

		void populate(ServerPlayer actor, StationBlock.Kind kind, StationNode core, FacilityService service, Progress state) {
			line(text("energy", state.pendingEnergy(), state.target(), state.settledEnergy()));
			if (kind == StationBlock.Kind.BENCH) {
				bench(actor, core.facility(), service);
				return;
			}
			var species = species(core);
			if (core.claim() != null) {
				var name = specimenName(species, state);
				if (kind != StationBlock.Kind.CONSOLE) line(text("specimen", name, state.researchPoints()));
				if (core.counter() > 0) line(text("counter", core.counter()));
				var server = actor.level().getServer();
				long deadline = FacilityLedger.get(server).deadline(core.facility(), core.link().unit());
				if (deadline > 0) line(text("meltdown", name, Math.max(0, deadline - server.overworld().getGameTime() + 19) / 20));
			} else if (core.recovering()) line(text("recovering"));
			else if (kind != StationBlock.Kind.CONSOLE) line(text("empty"));
			switch (kind) {
				case CORE -> {
					var room = FacilityRoom.scan(actor.level(), core);
					int rating = service.program(species).map(rule -> rule.risk().rating()).orElse(1);
					if (room == null) line(text("unsealed"));
					else line(text("stability", Math.round(100 * room.stability(actor.level(), rating)), rating));
					if (core.recovering()) return;
					if (core.claim() == null) choices.add(new Choice(text("register"), (player, api, node, input) -> {
						if (!node.register(player.level(), api)) return false;
						StationDialogs.notify(player, "registered");
						return true;
					}));
					else choices.add(new Choice(text("release"), (player, api, node, input) ->
							report(player, node.release(player, api))));
				}
				case CONSOLE -> {
					var incidents = FacilityLedger.get(actor.level().getServer()).incidents(core.facility());
					if (incidents != null && incidents.remaining() > 0) line(text("birds", incidents.remaining()));
					console(state);
					var station = position;
					choices.add(new Choice(text("hire", FacilitySettings.get(actor.level().getServer()).hireEmeralds()),
							(player, api, node, input) -> report(player, Employees.hire(player, station, node.facility()))));
					intake(actor, core);
					facilityResearch(actor, core.facility(), service);
					training(actor);
				}
				case ARCHIVE -> {
					var stages = FacilityLedger.get(actor.level().getServer()).archives(actor.getUUID(), core.facility());
					line(text("history", stages.size()));
					for (var stage : stages.stream().sorted().toList()) line(Component.literal(stage.toString()));
					for (var mode : List.of(Mode.MEMORY, Mode.TRACE, Mode.MIRROR)) {
						if (mode == Mode.MEMORY && stages.isEmpty() || !ChallengeSettings.get(actor.level().getServer(), mode).enabled()) continue;
						var station = position;
						choices.add(new Choice(Component.translatable(mode.id.toLanguageKey("challenge")), (player, api, node, input) ->
								report(player, Challenges.archive(player, station, node.facility(), mode))));
					}
				}
				case TERMINAL -> {
					if (core.claim() != null) terminal(actor, core, service, state, species);
				}
			}
		}

		private void facilityResearch(ServerPlayer actor, UUID facility, FacilityService service) {
			var ledger = FacilityLedger.get(actor.level().getServer());
			for (var species : ledger.researchSpecies(actor.getUUID(), facility)) {
				var stages = service.program(species).map(WorkProgram::stages)
						.or(() -> service.tool(species).map(ToolProgram::stages)).orElse(List.of());
				if (stages.isEmpty()) continue;
				var state = service.progress(actor, facility, species).orElse(null);
				if (state == null) continue;
				line(text("specimen", specimenName(species, state), state.researchPoints()));
				research(stages, species, state);
			}
		}

		private void bench(ServerPlayer actor, UUID facility, FacilityService service) {
			var ledger = FacilityLedger.get(actor.level().getServer());
			for (var species : ledger.blueprintSpecies(actor.getUUID(), facility)) {
				service.available(actor, facility, species).forEach((id, recipe) -> {
					var materials = recipe.ingredients().stream().<Component>map(item ->
							Component.literal(item.count() + " × ").append(itemName(item.item()))).toList();
					var output = itemName(recipe.output()).copy().append(" · " + recipe.output());
					line(text("cost", output, recipe.energy(), ComponentUtils.formatList(materials, Component.literal(", "))));
					choices.add(new Choice(text("craft", output), (player, api, node, input) ->
							report(player, api.manufacture(player, node.facility(), id, recipe))));
				});
			}
			if (choices.isEmpty()) line(text("no_recipes"));
		}

		private static Component itemName(Identifier item) {
			return Component.translatable(BuiltInRegistries.ITEM.getValue(item).getDescriptionId());
		}

		private void intake(ServerPlayer actor, StationNode core) {
			var server = actor.level().getServer();
			var ledger = FacilityLedger.get(server);
			var visit = ledger.visit(actor.getUUID(), core.facility());
			if (visit != null) {
				line(Component.translatable("screen.lobecorp.containment.visit_disguise"));
				choices.add(new Choice(Component.translatable("screen.lobecorp.containment.visit_approve"), (player, api, node, input) ->
						report(player, SpecimenIntake.approveVisit(player, node.facility(), visit.id()))));
				choices.add(new Choice(Component.translatable("screen.lobecorp.containment.visit_reject"), (player, api, node, input) ->
						report(player, FacilityLedger.get(player.level().getServer()).rejectVisit(player.getUUID(), node.facility(), visit.id()))));
			}
			var pool = SpecimenIntake.candidates(server);
			var rules = FacilitySettings.get(server);
			ledger.refundMissing(actor.getUUID(), core.facility(), pool);
			if (pool.isEmpty()) return;
			var intake = ledger.intake(actor.getUUID(), core.facility());
			long revision = intake.revision();
			if (intake.options().isEmpty()) {
				choices.add(new Choice(text("extract", rules.extractEnergy()), (player, api, node, input) ->
						report(player, SpecimenIntake.extract(player, node.facility()))));
			} else {
				for (var species : intake.options()) choices.add(new Choice(text("egg", species.toString()),
						(player, api, node, input) -> report(player, SpecimenIntake.deliver(player, node.facility(), species, revision, Items.AIR, 0))));
			}
			choices.add(new Choice(text("exchange", rules.exchangeEmeralds()), (player, api, node, input) ->
					report(player, SpecimenIntake.deliver(player, node.facility(), null, -1, Items.EMERALD, rules.exchangeEmeralds()))));
			choices.add(new Choice(text("trace"), (player, api, node, input) ->
					report(player, SpecimenIntake.deliver(player, node.facility(), null, -1, FacilityBlocks.TRACE.get(), 1))));
		}

		private void training(ServerPlayer actor) {
			for (var type : VirtueType.values()) {
				if (actor.getAttribute(type.attribute()) == null) continue;
				double points = Virtues.basePoints(actor, type);
				if (!Double.isFinite(points) || points >= FacilityLedger.TRAINING_LIMIT) continue;
				var name = Component.translatable("tooltip.lobecorp.equipment_requirements." + type.name().toLowerCase(Locale.ROOT));
				var label = Component.translatable("screen.lobecorp.containment.train", name,
						Math.round(points), FacilityLedger.trainingCost(points));
				choices.add(new Choice(label, (player, api, node, input) -> report(player,
						FacilityLedger.get(player.level().getServer()).train(player, node.facility(), type, points))));
			}
		}

		private void console(Progress state) {
			if (!state.active()) {
				inputs.add(new Input("target", new TextInput(200, text("target"), true, "10", 9, Optional.empty())));
				choices.add(new Choice(text("begin"), (player, api, node, input) -> input.length() <= 9
						&& input.matches("[1-9][0-9]*") && report(player, api.beginShift(player, node.facility(), Long.parseLong(input)))));
				return;
			}
			if (state.pendingEnergy() >= state.target()) choices.add(new Choice(text("settle"), (player, api, node, input) ->
					report(player, api.settleShift(player, node.facility()))));
			inputs.add(new Input("target", new TextInput(230, text("confirm"), true, "", 4, Optional.empty())));
			choices.add(new Choice(text("terminate"), (player, api, node, input) -> "STOP".equals(input)
					&& report(player, api.terminateShift(player, node.facility(),
							ContainmentConfig.emergencySettledEnergyPenalty()))));
		}

		private void terminal(ServerPlayer actor, StationNode core, FacilityService service, Progress state, Identifier species) {
			var program = service.program(species).orElse(null);
			if (program == null) {
				var tool = service.tool(species).orElse(null);
				if (tool == null) {
					line(text("unavailable"));
					return;
				}
				if (state.active()) {
					var programs = ToolPrograms.current(actor.level().getServer());
					var held = programs.held(actor, core);
					line(text("tool_mode", tool.mode().name(), tool.duration()));
					choices.add(new Choice(text(held ? "tool_return" : "tool_use"), (player, api, node, input) ->
							report(player, programs.use(player, node, held))));
				} else line(text("idle"));
				research(tool.stages(), species, state);
				return;
			}
			var work = service.status(actor, core.facility(), core.link().unit()).orElse(null);
			if (work != null) {
				line(text(work.paused() ? "paused" : "working", work.positive(), work.negative(), work.total()));
				choices.add(new Choice(text("cancel"), (player, api, node, input) ->
						report(player, api.cancel(player, node.facility(), node.link().unit()))));
			} else if (state.active()) {
				line(text("enter"));
				var station = position;
				var employees = Employees.available(actor, station, core.facility());
				for (var type : program.preferences().keySet().stream().sorted().toList()) {
					var label = type.getNamespace().equals("lobecorp")
							? Component.translatableWithFallback("screen.lobecorp.containment." + type.getPath(), type.toString())
							: Component.literal(type.toString());
					choices.add(new Choice(label, (player, api, node, input) -> {
						var job = new Assignment(node.facility(), node.link().unit(), node.version(), species, type);
						if (!api.start(player, player, job, new StationWork(node))) return false;
						StationDialogs.notify(player, "enter");
						return true;
					}));
					for (var employee : employees) {
						var id = employee.getUUID();
						var name = employee.getName().copy().append(" #" + employee.getId());
						choices.add(new Choice(Component.translatable("screen.lobecorp.containment.employee_assign", name, label),
								(player, api, node, input) -> report(player, Employees.assign(player, station, id, api, node,
										new Assignment(node.facility(), node.link().unit(), node.version(), species, type)))));
					}
				}
			} else line(text("idle"));
			research(program.stages(), species, state);
		}

		private static Component specimenName(Identifier species, Progress state) {
			if (species.getNamespace().equals("lobecorp") && !state.unlockedStages().contains(species.withSuffix("/identity"))) {
				return Component.translatableWithFallback(species.toLanguageKey("abnormality") + ".code", "???");
			}
			return Component.translatableWithFallback(species.toLanguageKey("entity"), species.toString());
		}

		private void research(List<WorkProgram.Stage> stages, Identifier species, Progress state) {
			int number = 0;
			for (var stage : stages) {
				number++;
				if (state.unlockedStages().contains(stage.id())) {
					disclose(species, stage.id());
					continue;
				}
				line(text("stage", number, stage.points()));
				var label = text("unlock_species", specimenName(species, state), stage.points());
				choices.add(new Choice(label, (player, api, node, input) ->
						report(player, api.unlock(player, node.facility(), species, stage.id()))));
				break;
			}
		}

		private void disclose(Identifier species, Identifier stage) {
			var prefix = species.getPath() + "/";
			if (!species.getNamespace().equals("lobecorp") || !stage.getNamespace().equals(species.getNamespace())
					|| !stage.getPath().startsWith(prefix)) {
				line(text("disclosed", stage.toString()));
				return;
			}
			var section = stage.getPath().substring(prefix.length());
			if (section.equals("identity")) return;
			var key = species.toLanguageKey("abnormality") + ".research." + section;
			line(text("disclosed", Component.translatableWithFallback(key + ".title", stage.toString())));
			line(Component.translatableWithFallback(key + ".details", ""));
			if (section.equals("escape_weapons")) line(Component.translatableWithFallback(key + ".relations", ""));
		}

		private static boolean report(ServerPlayer actor, boolean success) {
			if (success) StationDialogs.notify(actor, "success");
			return success;
		}
	}
}
