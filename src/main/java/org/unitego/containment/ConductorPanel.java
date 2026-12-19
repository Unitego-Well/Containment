package org.unitego.containment;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.CustomClickActionEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.containment.conductor.ConductorData.OrderType;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class ConductorPanel {
	record Open() implements CustomPacketPayload {
		static final Open REQUEST = new Open();
		static final Type<Open> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Containment.ID, "conductor"));
		@Override public Type<Open> type() { return TYPE; }
	}

	enum Command { JOIN, RELEASE, MOVE, RETURN, STOP, ATTACK }
	record Control(UUID token, int action, UUID target, BlockPos destination, List<UUID> selection, List<Offer> skills) implements CustomPacketPayload {
		static final UUID EMPTY = new UUID(0, 0);
		static final int SKILL = -3;
		static final int SKILL_AT = -4;
		static final StreamCodec<RegistryFriendlyByteBuf, Offer> OFFER = StreamCodec.composite(
				Identifier.STREAM_CODEC, Offer::id, ByteBufCodecs.BOOL, Offer::targeted, ByteBufCodecs.VAR_INT, Offer::remainingTicks, Offer::new);
		static final Type<Control> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Containment.ID, "squad"));
		static final StreamCodec<RegistryFriendlyByteBuf, Control> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, Control::token, ByteBufCodecs.VAR_INT, Control::action, UUIDUtil.STREAM_CODEC, Control::target,
				BlockPos.STREAM_CODEC, Control::destination, UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list(32)), Control::selection,
				OFFER.apply(ByteBufCodecs.list(CommandSkills.MAX_OFFERS)), Control::skills, Control::new);
		Control(UUID token, int action, UUID target, BlockPos destination, List<UUID> selection) {
			this(token, action, target, destination, selection, List.of());
		}
		@Override public Type<Control> type() { return TYPE; }
	}
	private record Session(UUID key, int opened, ResourceKey<Level> level, UUID target, BlockPos destination,
	                       List<UUID> members, List<Command> actions, boolean camera) {
		boolean current(ServerPlayer actor, int now) {
			return level == actor.level().dimension() && now - opened < 600;
		}
	}
	private final Map<ServerPlayer, Session> sessions = new IdentityHashMap<>();
	private final Set<UUID> processing = new HashSet<>();

	static void register(RegisterPayloadHandlersEvent event) {
		event.registrar("2").playBidirectional(Control.TYPE, Control.CODEC, (command, context) -> {
			if (context.player() instanceof ServerPlayer actor && eligible(actor)) {
				var reply = WorkPrograms.current(actor.level().getServer()).conductor.control(actor, command);
				if (reply != null) PacketDistributor.sendToPlayer(actor, reply);
			}
		});
		event.registrar("1").playToServer(Open.TYPE, StreamCodec.unit(Open.REQUEST), (request, context) -> {
			if (context.player() instanceof ServerPlayer actor && eligible(actor)) {
				WorkPrograms.current(actor.level().getServer()).conductor.open(actor);
			}
		});
	}

	private static boolean eligible(ServerPlayer actor) {
		return actor.isAlive() && !actor.isSpectator() && actor.level().getServer().getPlayerList().getPlayer(actor.getUUID()) == actor;
	}

	static boolean permitted(ServerPlayer actor, Mob mob) {
		return actor.level() == mob.level() && ConductorOrders.controllable(mob) && actor.distanceToSqr(mob) <= 64 * 64
				&& (mob instanceof Employee employee ? employee.supervisedBy(actor.getUUID())
				: actor.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER));
	}

	private static String team(ServerPlayer actor) { return "supervisor/" + actor.getUUID(); }

	private static boolean member(ServerPlayer actor, ConductorData data, Mob mob) {
		if (!permitted(actor, mob) || !ConductorOrders.assigned(mob)) return false;
		var unit = data.unit(mob.getUUID());
		return unit != null && team(actor).equals(unit.team())
				&& unit.dimension().equals(actor.level().dimension().identifier().toString());
	}

	private static Mob sight(ServerPlayer actor, Vec3 end) {
		var eye = actor.getEyePosition();
		Mob nearest = null;
		double distance = eye.distanceToSqr(end);
		for (var mob : actor.level().getEntitiesOfClass(Mob.class, new AABB(eye, end).inflate(0.3), Mob::isAlive)) {
			var hit = mob.getBoundingBox().inflate(0.15).clip(eye, end);
			if (hit.isEmpty() || eye.distanceToSqr(hit.get()) >= distance || !actor.hasLineOfSight(mob)) continue;
			distance = eye.distanceToSqr(hit.get());
			nearest = mob;
		}
		return nearest;
	}

	void expire(int now) {
		sessions.entrySet().removeIf(entry -> entry.getKey().isRemoved() || !entry.getValue().current(entry.getKey(), now));
	}

	private static List<Mob> nearby(ServerPlayer actor, ConductorData data) {
		return actor.level().getEntitiesOfClass(Mob.class, actor.getBoundingBox().inflate(64), mob -> member(actor, data, mob))
				.stream().sorted(Comparator.comparing(Mob::getUUID)).limit(32).toList();
	}

	static boolean validSelection(List<UUID> roster, List<UUID> chosen) {
		return chosen.size() <= 32 && chosen.stream().distinct().count() == chosen.size() && roster.containsAll(chosen);
	}

	Control control(ServerPlayer actor, Control input) {
		var supervisor = actor.getUUID();
		if (!processing.add(supervisor)) return null;
		try {
			return handle(actor, input);
		} finally {
			processing.remove(supervisor);
		}
	}

	private Control handle(ServerPlayer actor, Control input) {
		var server = actor.level().getServer();
		int now = server.getTickCount();
		var previous = sessions.get(actor);
		if (previous != null && previous.opened == now) return null;
		boolean accepted = input.action == -1;
		if (accepted) {
			if (!input.token.equals(Control.EMPTY) || !input.skills.isEmpty()
					|| previous != null && now - previous.opened < 5) return null;
		} else {
			if (previous == null || !previous.camera || !previous.key.equals(input.token)) return null;
			sessions.remove(actor);
			if (!previous.current(actor, now)) return null;
			accepted = validSelection(previous.members, input.selection) && dispatch(actor, previous, input);
		}
		var units = nearby(actor, ConductorData.get(server));
		var roster = units.stream().map(Mob::getUUID).toList();
		int focus = input.selection.size() == 1 ? roster.indexOf(input.selection.getFirst()) : -1;
		var skills = focus < 0 ? List.<Offer>of() : CommandSkills.available(units.get(focus));
		var key = UUID.randomUUID();
		sessions.put(actor, new Session(key, now, actor.level().dimension(), null, null, roster, List.of(), true));
		return new Control(key, accepted ? -1 : -2, focus < 0 ? Control.EMPTY : roster.get(focus), BlockPos.ZERO, roster, skills);
	}

	private boolean dispatch(ServerPlayer actor, Session previous, Control input) {
		if (input.action == Control.SKILL || input.action == Control.SKILL_AT) return cast(actor, input);
		if (input.action < 0 || input.action >= Command.values().length || !input.skills.isEmpty()) return false;
		var members = input.selection.isEmpty() ? previous.members : input.selection;
		return execute(actor, Command.values()[input.action], input.target, input.destination, members);
	}

	static boolean cast(ServerPlayer actor, Control request) {
		if (request.selection.size() != 1 || request.skills.size() != 1) return false;
		var level = actor.level();
		var data = ConductorData.get(level.getServer());
		if (!(level.getEntity(request.selection.getFirst()) instanceof Mob caster) || !member(actor, data, caster)) return false;
		return cast(actor, data, caster, request);
	}

	static boolean cast(ServerPlayer actor, ConductorData data, Mob caster, Control request) {
		boolean ground = request.action == Control.SKILL_AT;
		if (!(caster instanceof CommandSkills provider) || (!ground && request.action != Control.SKILL) || request.skills.size() != 1
				|| request.selection.size() != 1 || !request.selection.getFirst().equals(caster.getUUID())) return false;
		var unit = data.unit(caster.getUUID());
		if (unit == null || !team(actor).equals(unit.team())) return false;
		var skill = request.skills.getFirst();
		if (skill.remainingTicks() != 0 || !CommandSkills.available(caster).contains(skill)) return false;
		Mob target = caster;
		Vec3 position = null;
		if (ground) {
			if (!skill.targeted() || !request.target.equals(Control.EMPTY) || caster.level() != actor.level()) return false;
			double range = provider.commandPositionRange(skill.id());
			if (!(range > 0)) return false;
			position = groundPosition(actor, request.destination);
			if (position == null || !CommandSkills.canTargetPosition(actor, position, 32)
					|| !CommandSkills.canTargetPosition(caster, position, range)) return false;
		} else if (skill.targeted()) {
			if (request.target.equals(Control.EMPTY) || !(actor.level().getEntity(request.target) instanceof Mob victim) || victim instanceof Employee
					|| actor.distanceToSqr(victim) > 32 * 32 || actor.isAlliedTo(victim) || !actor.hasLineOfSight(victim)
					|| !caster.hasLineOfSight(victim) || !data.canTarget(caster.getUUID(), victim)) return false;
			target = victim;
		} else if (!request.target.equals(Control.EMPTY)) return false;
		// 持续工作由单位一次性替换原指令。预先 STOP 会误触发取消冷却并丢失原工作目标。
		if (caster instanceof Sweeper && SweeperCleanup.order(skill.id()) != null) {
			return provider.commandSkill(skill.id(), target);
		}
		if (!data.update(caster, state -> state.command(OrderType.NONE, null, caster.position()))) return false;
		var stopped = data.unit(caster.getUUID());
		boolean accepted = false;
		try {
			accepted = ground ? provider.commandSkillAt(skill.id(), position) : provider.commandSkill(skill.id(), target);
			return accepted;
		} finally {
			if (!accepted && stopped != null && stopped.equals(data.unit(caster.getUUID()))) {
				data.update(caster, state -> state.read(unit));
			}
		}
	}

	private static Vec3 groundPosition(ServerPlayer actor, BlockPos destination) {
		var level = actor.level();
		var support = destination.below();
		if (level.isOutsideBuildHeight(destination) || level.isOutsideBuildHeight(support)
				|| !level.getWorldBorder().isWithinBounds(destination) || !level.isLoaded(destination)) return null;
		// 只传方块坐标，在服务端按格子中心重新取台阶等实际支撑面的高度。
		var hit = level.clip(new ClipContext(destination.getCenter(), Vec3.atBottomCenterOf(support),
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
		return hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP && hit.getBlockPos().equals(support)
				? hit.getLocation() : null;
	}

	void open(ServerPlayer actor) {
		var level = actor.level();
		int now = level.getServer().getTickCount();
		var previous = sessions.get(actor);
		if (processing.contains(actor.getUUID()) || previous != null && now - previous.opened < 5) return;
		var data = ConductorData.get(level.getServer());
		var hit = actor.pick(32, 1, false);
		var target = sight(actor, hit.getLocation());
		var destination = hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
				? block.getBlockPos().relative(block.getDirection()) : null;
		var members = nearby(actor, data);
		var buttons = new ArrayList<ActionButton>();
		var actions = new ArrayList<Command>();
		var key = UUID.randomUUID();
		var body = StationDialogs.text("squad", members.size()).copy();
		for (var mob : members) {
			var order = data.unit(mob.getUUID()).order();
			body.append("\n").append(mob.getName()).append(" #" + mob.getId() + " · " + order.name());
		}
		if (target != null) {
			body.append("\n").append(StationDialogs.text("pointed", target.getName()));
			if (member(actor, data, target)) actions.add(Command.RELEASE);
			else if (permitted(actor, target) && data.unit(target.getUUID()) == null && !ConductorOrders.assigned(target)) actions.add(Command.JOIN);
			if (!(target instanceof Employee) && !members.isEmpty() && data.unit(target.getUUID()) == null) actions.add(Command.ATTACK);
		}
		if (!members.isEmpty()) {
			if (destination != null) actions.add(Command.MOVE);
			actions.add(Command.RETURN);
			actions.add(Command.STOP);
		}
		for (var action : actions) {
			var payload = new CompoundTag();
			payload.putString("token", key.toString());
			payload.putInt("choice", buttons.size());
			var label = switch (action) {
				case JOIN -> StationDialogs.text("join");
				case RETURN -> Component.translatable("screen.lobecorp.conductor.order_return");
				default -> Component.translatable("screen.lobecorp.conductor." + action.name().toLowerCase(Locale.ROOT));
			};
			buttons.add(new ActionButton(new CommonButtonData(label, 150), Optional.of(new CustomAll(Open.TYPE.id(), Optional.of(payload)))));
		}
		var close = new ActionButton(new CommonButtonData(Component.translatable("gui.done"), 150), Optional.empty());
		if (buttons.isEmpty()) buttons.add(close);
		sessions.put(actor, new Session(key, now, level.dimension(), target == null ? null : target.getUUID(), destination,
				members.stream().map(Mob::getUUID).toList(), List.copyOf(actions), false));
		var common = new CommonDialogData(Component.translatable("screen.lobecorp.conductor.title"), Optional.empty(), true, false,
				DialogAction.CLOSE, List.of(new PlainMessage(body, 280)), List.of());
		actor.openDialog(Holder.direct(new MultiActionDialog(common, buttons, actions.isEmpty() ? Optional.empty() : Optional.of(close), 2)));
	}

	static void click(CustomClickActionEvent event) {
		if (!Open.TYPE.id().equals(event.getIdentifier())) return;
		event.setCanceled(true);
		var actor = event.getPlayer();
		if (actor == null || !eligible(actor) || !(event.getPayload() instanceof CompoundTag input)) return;
		var panel = WorkPrograms.current(actor.level().getServer()).conductor;
		StationDialogs.notify(actor, panel.submit(actor, input) ? "success" : "failed");
	}

	boolean submit(ServerPlayer actor, CompoundTag input) {
		var session = sessions.get(actor);
		if (session == null || session.camera || !session.key.toString().equals(input.getStringOr("token", ""))) return false;
		sessions.remove(actor);
		int choice = input.getIntOr("choice", -1);
		if (!session.current(actor, actor.level().getServer().getTickCount())
				|| choice < 0 || choice >= session.actions.size()) return false;
		return execute(actor, session.actions.get(choice), session.target, session.destination, session.members);
	}

	private boolean execute(ServerPlayer actor, Command action, UUID targetId, BlockPos point, List<UUID> members) {
		var level = actor.level();
		var data = ConductorData.get(level.getServer());
		Mob target = targetId != null && level.getEntity(targetId) instanceof Mob mob ? mob : null;
		if (action == Command.JOIN || action == Command.RELEASE || action == Command.ATTACK) {
			if (target == null || target.level() != level || !target.isAlive() || target.isRemoved()
					|| actor.distanceToSqr(target) > 32 * 32 || !actor.hasLineOfSight(target)) return false;
			if (action == Command.RELEASE) {
				if (!member(actor, data, target)) return false;
				data.remove(targetId);
				return true;
			}
			if (data.unit(targetId) != null || ConductorOrders.assigned(target)) return false;
			if (action == Command.JOIN) {
				if (!permitted(actor, target)) return false;
				data.putTeam(team(actor));
				return data.join(target, team(actor));
			}
			if (target instanceof Employee || actor.isAlliedTo(target)) return false;
		}
		int issued = 0;
		for (var id : members) {
			if (!(level.getEntity(id) instanceof Mob mob) || !member(actor, data, mob)) continue;
			var order = switch (action) {
				case MOVE -> OrderType.MOVE;
				case RETURN -> OrderType.RETURN;
				case ATTACK -> OrderType.ATTACK;
				case STOP -> OrderType.NONE;
				default -> throw new IllegalStateException();
			};
			if (order == OrderType.ATTACK && !data.canTarget(id, target)) continue;
			var unit = data.unit(id);
			var destination = switch (order) {
				case MOVE -> slot(point, issued, members.size());
				case RETURN -> unit.origin() == null ? mob.position() : unit.origin().vector();
				case ATTACK -> target.position();
				default -> mob.position();
			};
			var pos = BlockPos.containing(destination);
			if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos)) continue;
			if (order == OrderType.MOVE && actor.position().distanceToSqr(destination) > 40 * 40) continue;
			var victim = order == OrderType.ATTACK ? targetId : null;
			if (data.update(mob, state -> state.command(order, victim, destination))) issued++;
		}
		return issued > 0;
	}

	static Vec3 slot(BlockPos center, int index, int count) {
		int width = (int) Math.ceil(Math.sqrt(count));
		return Vec3.atBottomCenterOf(center.offset(2 * (index % width) - width + 1, 0, 2 * (index / width) - (count - 1) / width));
	}
}
