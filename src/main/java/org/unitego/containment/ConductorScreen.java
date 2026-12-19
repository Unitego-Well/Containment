package org.unitego.containment;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.lwjgl.glfw.GLFW;
import org.unitego.containment.ConductorPanel.Command;
import org.unitego.containment.ConductorPanel.Control;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class ConductorScreen extends Screen {
	public record View(Vec3 eye, float yaw, float pitch) {}
	private static final int CARD_WIDTH = 122;
	private static final int CARD_HEIGHT = 20;
	private static final List<Command> BAR = List.of(Command.MOVE, Command.ATTACK, Command.STOP, Command.RETURN, Command.JOIN, Command.RELEASE);
	private static KeyMapping left;
	private static KeyMapping right;
	private static KeyMapping follow;
	private final KeyMapping toggle;
	private final LocalPlayer owner;
	private final ClientLevel world;
	private final Set<Integer> down = new HashSet<>();
	private final Set<UUID> selected = new HashSet<>();
	private List<UUID> members = List.of();
	private List<Offer> skills = List.of();
	private Offer aiming;
	private int skillOffset;
	private UUID token = Control.EMPTY;
	private UUID following;
	private Command action = Command.MOVE;
	private Vec3 pivot;
	private float heading;
	private double zoom = 24;
	private long lastFrame = System.nanoTime();
	private int refresh;
	private int first;
	private int errorTicks;

	ConductorScreen(LocalPlayer player, KeyMapping toggle) {
		super(Component.translatable("screen.lobecorp.conductor.title"));
		this.toggle = toggle;
		owner = player;
		world = Minecraft.getInstance().level;
		pivot = owner.position();
		heading = owner.getYRot();
	}

	static void register(RegisterKeyMappingsEvent event, KeyMapping.Category category) {
		left = new KeyMapping("key.lobecorp.conductor.rotate_left", GLFW.GLFW_KEY_Q, category);
		right = new KeyMapping("key.lobecorp.conductor.rotate_right", GLFW.GLFW_KEY_E, category);
		follow = new KeyMapping("key.lobecorp.conductor.follow", GLFW.GLFW_KEY_F, category);
		event.register(left);
		event.register(right);
		event.register(follow);
	}

	@Override public boolean isPauseScreen() { return false; }
	@Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {}
	public boolean active() {
		return minecraft.player == owner && minecraft.level == world && owner.isAlive() && !owner.isSpectator();
	}

	@Override public void tick() {
		if (!active()) { onClose(); return; }
		if (errorTicks > 0) errorTicks--;
		if (--refresh <= 0) {
			ClientPacketDistributor.sendToServer(new Control(Control.EMPTY, -1, Control.EMPTY, owner.blockPosition(), List.copyOf(selected)));
			refresh = selected.size() == 1 ? 20 : 100;
		}
	}

	void receive(Control update) {
		token = update.token();
		members = List.copyOf(update.selection());
		selected.retainAll(members);
		skills = selected.size() == 1 && selected.contains(update.target()) ? List.copyOf(update.skills()) : List.of();
		if (aiming != null && !skills.contains(aiming)) aiming = null;
		skillOffset = Math.clamp(skillOffset, 0, Math.max(0, skills.size() - rows()));
		if (following != null && !members.contains(following)) following = null;
		if (update.action() == -2) errorTicks = 50;
		first = Math.clamp(first, 0, Math.max(0, members.size() - rows()));
	}

	private int rows() { return Math.max(1, (height - 88) / CARD_HEIGHT); }
	private int axis(int positive, int negative) { return (down.contains(positive) ? 1 : 0) - (down.contains(negative) ? 1 : 0); }

	public View frame(float partial) {
		long now = System.nanoTime();
		double seconds = Math.clamp((now - lastFrame) / 1.0e9, 0, 0.05);
		lastFrame = now;
		heading = Mth.wrapDegrees(heading + (float) (axis(GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_LEFT) * 40 * seconds));
		var forward = Vec3.directionFromRotation(0, heading);
		var motion = forward.scale(axis(GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_S))
				.add(Vec3.directionFromRotation(0, heading + 90).scale(axis(GLFW.GLFW_KEY_D, GLFW.GLFW_KEY_A)));
		if (motion.lengthSqr() > 0) {
			following = null;
			var next = pivot.add(motion.normalize().scale(13 * seconds));
			if (next.distanceToSqr(owner.position()) <= 64 * 64) pivot = next;
		} else if (following != null && world.getEntity(following) instanceof Mob mob) pivot = mob.getPosition(partial);
		return new View(pivot.subtract(Vec3.directionFromRotation(58, heading).scale(zoom)), heading, 58);
	}

	private int key(KeyEvent event) {
		if (left.matches(event)) return GLFW.GLFW_KEY_LEFT;
		if (right.matches(event)) return GLFW.GLFW_KEY_RIGHT;
		return event.key();
	}

	@Override public boolean keyPressed(KeyEvent event) {
		if (toggle.matches(event)) { onClose(); return true; }
		if (follow.matches(event)) {
			following = following == null && selected.size() == 1 ? selected.iterator().next() : null;
			return true;
		}
		int index = event.key() - GLFW.GLFW_KEY_1;
		if (index >= 0 && index < BAR.size()) { choose(BAR.get(index)); return true; }
		if (event.key() == GLFW.GLFW_KEY_SPACE) { pivot = owner.position(); following = null; return true; }
		down.add(key(event));
		return super.keyPressed(event);
	}
	@Override public boolean keyReleased(KeyEvent event) {
		down.remove(key(event));
		return super.keyReleased(event);
	}

	@Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (mouseX >= width - CARD_WIDTH - 8 && skills.size() > rows()) skillOffset = Math.clamp(skillOffset - (int) Math.signum(vertical), 0, skills.size() - rows());
		else if (mouseX < CARD_WIDTH + 8 && members.size() > rows()) first = Math.clamp(first - (int) Math.signum(vertical), 0, members.size() - rows());
		else zoom = Math.clamp(zoom - 3 * vertical, 6, 80);
		return true;
	}

	private int barWidth() { return Math.clamp((width - 12) / BAR.size(), 1, 94); }
	private int barLeft() { return (width - barWidth() * BAR.size()) / 2; }
	private void choose(Command next) {
		aiming = null;
		action = next;
		if (next == Command.STOP || next == Command.RETURN) send(next, null, owner.blockPosition());
	}

	@Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (!active()) return false;
		if (event.y() >= height - 28 && event.x() >= barLeft()) {
			int index = (int) (event.x() - barLeft()) / barWidth();
			if (index < BAR.size()) choose(BAR.get(index));
			return true;
		}
		if (!skills.isEmpty() && event.x() >= width - CARD_WIDTH - 8 && event.y() >= 28 && event.y() < 28 + rows() * CARD_HEIGHT) {
			int index = skillOffset + (int) (event.y() - 28) / CARD_HEIGHT;
			if (index < skills.size() && skills.get(index).remainingTicks() == 0) {
				aiming = skills.get(index);
				if (!aiming.targeted()) cast(null, null);
			}
			return true;
		}
		if (event.x() <= CARD_WIDTH + 8 && event.y() >= 8 && event.y() < 28 + rows() * CARD_HEIGHT) {
			skills = List.of();
			aiming = null;
			skillOffset = 0;
			refresh = 5;
			if (event.y() < 28) { selected.clear(); following = null; return true; }
			int index = first + (int) (event.y() - 28) / CARD_HEIGHT;
			if (index < members.size()) {
				var id = members.get(index);
				if (!selected.add(id)) selected.remove(id);
				if (twice) following = id;
			}
			return true;
		}
		var camera = minecraft.gameRenderer.getMainCamera();
		var start = camera.position();
		var ray = camera.getNearPlane(camera.getFov()).getPointOnPlane((float) (event.x() / width * 2 - 1),
				(float) (1 - event.y() / height * 2)).normalize();
		var hit = world.clip(new ClipContext(start, start.add(ray.scale(192)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
		var end = hit.getLocation();
		Mob nearest = null;
		double distance = start.distanceToSqr(end);
		for (var mob : world.getEntitiesOfClass(Mob.class, new AABB(start, end).inflate(0.25), Mob::isAlive)) {
			var point = mob.getBoundingBox().inflate(0.2).clip(start, end);
			if (point.isPresent() && start.distanceToSqr(point.get()) < distance) {
				distance = start.distanceToSqr(point.get());
				nearest = mob;
			}
		}
		if (aiming != null) {
			if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) aiming = null;
			else if (nearest != null) cast(nearest, null);
			else if (hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP
					&& world.hasChunkAt(hit.getBlockPos())) cast(null, hit.getBlockPos().above());
			return true;
		}
		var command = event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT ? Command.MOVE : action;
		if (command == Command.MOVE && hit.getType() != HitResult.Type.BLOCK) return true;
		if (command != Command.MOVE && nearest == null) return true;
		send(command, nearest, hit.getBlockPos().relative(hit.getDirection()));
		return true;
	}

	private void cast(Mob target, BlockPos ground) {
		if (Control.EMPTY.equals(token) || selected.size() != 1) return;
		if (ground != null && (!(world.getEntity(selected.iterator().next()) instanceof CommandSkills provider)
				|| !(provider.commandPositionRange(aiming.id()) > 0))) return;
		ClientPacketDistributor.sendToServer(new Control(token, ground == null ? Control.SKILL : Control.SKILL_AT,
				target == null ? Control.EMPTY : target.getUUID(), ground == null ? owner.blockPosition() : ground,
				List.copyOf(selected), List.of(aiming)));
		aiming = null;
		token = Control.EMPTY;
		refresh = 20;
	}

	private void send(Command command, Mob target, BlockPos point) {
		if (Control.EMPTY.equals(token)) return;
		ClientPacketDistributor.sendToServer(new Control(token, command.ordinal(), target == null ? Control.EMPTY : target.getUUID(),
				point, members.stream().filter(selected::contains).toList()));
		token = Control.EMPTY;
		refresh = 40;
	}

	@Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
		if (!active()) return;
		graphics.fill(6, 6, 10 + CARD_WIDTH, 27, 0xEE252830);
		graphics.text(font, StationDialogs.text("roster", selected.isEmpty() ? members.size() : selected.size(), members.size()), 12, 13, 0xFFFECA62);
		for (int index = first; index < Math.min(first + rows(), members.size()); index++) {
			var id = members.get(index);
			int top = 28 + (index - first) * CARD_HEIGHT;
			graphics.fill(6, top, 10 + CARD_WIDTH, top + 19, selected.contains(id) ? 0xEE705330 : 0xDD181C23);
			if (world.getEntity(id) instanceof Mob mob) {
				graphics.text(font, font.plainSubstrByWidth(mob.getName().getString() + " #" + mob.getId(), CARD_WIDTH - 8), 11, top + 3, 0xFFFFFFFF);
				graphics.fill(10, top + 15, 10 + (int) (CARD_WIDTH * Math.clamp(mob.getHealth() / mob.getMaxHealth(), 0, 1)), top + 17, 0xFF74D69C);
			}
		}
		for (int index = skillOffset; index < Math.min(skillOffset + rows(), skills.size()); index++) {
			var skill = skills.get(index);
			int top = 28 + (index - skillOffset) * CARD_HEIGHT;
			int pos = width - CARD_WIDTH - 8;
			var label = Component.translatable(skill.id().toLanguageKey("entity_skill")).getString();
			var remaining = skill.remainingTicks() > 0 ? " " + Math.ceilDiv(skill.remainingTicks(), 20) + "s" : "";
			graphics.fill(pos, top, width - 6, top + 19, skill.equals(aiming) ? 0xEE705330 : 0xDD181C23);
			graphics.text(font, font.plainSubstrByWidth(label, CARD_WIDTH - 9 - font.width(remaining)) + remaining,
					pos + 4, top + 5, remaining.isEmpty() ? 0xFFFECA62 : 0xFFA0A0A0);
		}
		int start = barLeft();
		for (int index = 0; index < BAR.size(); index++) {
			var command = BAR.get(index);
			int pos = start + index * barWidth();
			var label = StationDialogs.text("command_" + command.name().toLowerCase(Locale.ROOT));
			graphics.fill(pos, height - 28, pos + barWidth() - 1, height - 5, command == action ? 0xFF905A1C : 0xEF1C2027);
			graphics.text(font, (index + 1) + " " + label.getString(), pos + 4, height - 20, 0xFFFFDB91);
		}
		graphics.text(font, StationDialogs.text(errorTicks > 0 ? "rejected" : "camera_help"), start, height - 42,
				errorTicks > 0 ? 0xFFFF6262 : 0xFFFFFFFF);
	}
}
