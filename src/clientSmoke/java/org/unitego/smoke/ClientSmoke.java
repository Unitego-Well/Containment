package org.unitego.smoke;

import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.unitego.containment.ChallengeDisplay;
import org.unitego.containment.ChallengeWaves;
import org.unitego.containment.ConductorScreen;
import org.unitego.containment.conductor.ConductorData;
import org.unitego.seedoflight.api.client.GeoAssets;
import org.unitego.seedoflight.api.client.PlayerPoses;
import org.unitego.seedoflight.api.client.WorldEffects;
import org.unitego.seedoflight.api.client.horde.HordeBatch;
import org.unitego.seedoflight.api.client.horde.HordeMeshCache;
import org.unitego.seedoflight.api.client.horde.HordeSplitState;
import org.unitego.seedoflight.api.client.horde.HordeVisualDefinition;
import org.unitego.seedoflight.api.client.horde.RegionBox;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.horde.HordeWave;
import org.unitego.seedoflight.api.text.TextEffects;
import org.unitego.seedoflight.api.text.TextLayer;
import org.unitego.seedoflight.api.transform.LcTransform;
import org.unitego.seedoflight.api.virtue.VirtueType;
import org.unitego.seedoflight.api.virtue.Virtues;
import org.unitego.seedoflight.api.virtual.VirtualSpace;
import org.unitego.seedoflight.api.volume.CutEvent;
import org.unitego.seedoflight.api.volume.SdfPlacement;
import org.unitego.seedoflight.api.volume.util.SdfQueryUtil;
import org.unitego.smoke.mixin.ConductorAccess;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Mod(value = "containment_smoke", dist = Dist.CLIENT)
public final class ClientSmoke {
	private static final Identifier CAN = Identifier.parse("lobecorp:canned_enkephalin");
	private static final Identifier VIRTUAL = Identifier.parse("containment_smoke:child");
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final Identifier EQUIPMENT = Identifier.parse("lobecorp:magic_bullet_weapon");
	private static final Identifier GUARD = Identifier.parse("lobecorp:the_queen_of_hatred_damage_reduction");
	private static final Identifier MIMICRY = Identifier.parse("lobecorp:mimicry_weapon");
	private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
	private final String peer = System.getProperty("containment.peerRole");
	private Phase phase = Phase.TITLE;
	private CompletableFuture<int[]> entities;
	private CompletableFuture<Integer> sweeper;
	private CompletableFuture<int[]> violet;
	private CompletableFuture<VirtualSpace.Node> parent;
	private int trackingStep;
	private CompletableFuture<Boolean> applied;
	private CompletableFuture<Boolean> backHit;
	private boolean motionReceived;
	private boolean waveDrawn;
	private HordeBatch secondBatch;
	private HordeVisualDefinition visual;
	private CompletableFuture<Void> reload;
	private int frames;
	private int cuts;
	private boolean poseSeen;
	private boolean poseCleared;
	private boolean replaced;
	private boolean handSubmitted;
	private boolean vanillaRestored;
	private boolean confirmedTestDimension;
	private boolean starRendered;
	private boolean drinking;
	private boolean canAnimated;

	public ClientSmoke() {
		NeoForge.EVENT_BUS.addListener(this::tick);
		NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, (RenderHandEvent event) -> {
			if (phase == Phase.DRINK && event.getHand() == InteractionHand.MAIN_HAND && event.isCanceled()) canAnimated = true;
			if (phase != Phase.HAND || event.getHand() != InteractionHand.MAIN_HAND) return;
			if (event.isCanceled()) handSubmitted = true;
			else if (handSubmitted) vanillaRestored = true;
		});
		NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent.AfterOpaqueFeatures event) -> {
			if (phase == Phase.STARS && !starRendered) {
				starRendered = event.getLevelRenderState().entityRenderStates.stream()
						.anyMatch(state -> state.getClass().getSimpleName().equals("MagicStarRenderState"));
			}
			if (phase != Phase.CUT) return;
			var player = Minecraft.getInstance().player;
			for (var state : event.getLevelRenderState().entityRenderStates) {
				if (!(state instanceof AvatarRenderState avatar) || player == null || avatar.id != player.getId()) continue;
				var frame = avatar.getRenderData(PlayerPoses.FRAME);
				if (frame != null && frame.arm() == player.getMainArm() && frame.grip().matrix().isFinite()) poseSeen = true;
				if (replaced && poseSeen && frame == null) poseCleared = true;
			}
		});
		NeoForge.EVENT_BUS.addListener((CutEvent event) -> {
			if (phase == Phase.CUT && SdfQueryUtil.contains(event.program(), new Vec3(0, 0, 0.96), 0)) cuts++;
		});
	}

	private static int specimen(ServerPlayer player, String name, int side) {
		var level = player.level();
		var type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.fromNamespaceAndPath("lobecorp", name)).orElseThrow();
		if (!(type.create(level, EntitySpawnReason.COMMAND) instanceof Mob mob)) throw new IllegalStateException(name);
		var forward = player.getLookAngle();
		mob.setPos(player.position().add(forward.scale(side == 0 ? 2 : 5)).add(forward.z * side, 0, -forward.x * side));
		boolean commandable = name.equals("the_queen_of_hatred");
		mob.setNoAi(!commandable);
		mob.setNoGravity(true);
		if (!level.addFreshEntity(mob)) throw new IllegalStateException(name);
		if (commandable) {
			var roster = ConductorData.get(level.getServer());
			var team = "supervisor/" + player.getUUID();
			roster.putTeam(team);
			if (!roster.join(mob, team)) throw new IllegalStateException("Cannot add test member");
		}
		return mob.getId();
	}

	private static void checkSplitTexture(Vec3 origin) {
		GpuTextureView grown;
		try (var split = new HordeSplitState()) {
			var initial = split.view();
			var regions = new LinkedHashMap<String, RegionBox>();
			for (int index = 0; index < 12; index++) {
				regions.put("member/" + index, new RegionBox(origin.x + index * 5, origin.y, origin.z, 1, 2, 1));
			}
			split.update(regions, origin, 0);
			split.update(regions, origin, 20);
			if (split.count() != 12 || split.circles().getFirst().radius() < 0.49 || !initial.isClosed()
					|| split.view().isClosed() || split.view().getWidth(0) < split.count() * HordeSplitState.WORDS) {
				throw new IllegalStateException("Invalid split texture growth");
			}
			grown = split.view();
			regions.clear();
			split.update(regions, origin, 21);
			split.update(regions, origin, 61);
			if (split.count() != 0) throw new IllegalStateException("Split circles did not retire");
		}
		if (!grown.isClosed()) throw new IllegalStateException("Split texture leaked");
		LOGGER.info("SMOKE Horde split texture resized, updated and released");
	}

	private static void checkWorldVisuals(Minecraft game) {
		checkSplitTexture(game.player.position());
		checkTextLayers(game.font);
		var placement = new SdfPlacement(game.player.position(), SdfPlacement.identity().rotation(), 1);
		if (WorldEffects.play(Identifier.parse("containment_smoke:missing"), placement, 5)) {
			throw new IllegalStateException("Missing effect did not fall back");
		}
		boolean photon = Boolean.getBoolean("containment.smokePhoton");
		if (photon != ModList.get().isLoaded("photon") || photon != WorldEffects.play(
				Identifier.parse("containment_smoke:first_effect"), placement, 5)) {
			throw new IllegalStateException("Wrong Photon playback result");
		}
		LOGGER.info("SMOKE Photon playback={} missing resource fallback=true", photon);
	}

	private static void checkTextLayers(Font font) {
		var label = TextEffects.layers(Component.literal("Q"), new TextLayer.Outline(0xaa2266, true));
		var glyphs = new ArrayList<TextRenderable.Styled>();
		font.prepareText(label.getVisualOrderText(), 0, 0, -1, false, false, 0).visit(new Font.GlyphVisitor() {
			@Override public void acceptGlyph(TextRenderable.Styled glyph) { glyphs.add(glyph); }
			@Override public void acceptEffect(TextRenderable effect) { throw new AssertionError("Unexpected decoration"); }
		});
		if (glyphs.size() != 1) throw new IllegalStateException("Expected a single outlined glyph");

		var glyph = glyphs.getFirst();
		var pipeline = glyph.renderType(Font.DisplayMode.SEE_THROUGH, false).pipeline();
		if (!pipeline.getLocation().getPath().startsWith("generated/text_stack_")) {
			throw new IllegalStateException("Missing outline pipeline " + pipeline.getLocation());
		}

		var vertices = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, pipeline.getVertexFormat());
		glyph.render(new Matrix4f(), vertices, 0xF000F0, true);
		try (var mesh = vertices.buildOrThrow()) {
			if (mesh.drawState().indexCount() == 0) throw new IllegalStateException("Empty outline");
		}
		LOGGER.info("SMOKE text outline pipeline={} vertices ready", pipeline.getLocation());
	}

	private void tick(ClientTickEvent.Post event) {
		if (phase == Phase.DONE) return;
		var game = Minecraft.getInstance();
		long handle = game.getWindow().handle();
		if (GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_VISIBLE) != 0 || GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) != 0
				|| game.mouseHandler.isMouseGrabbed() || System.nanoTime() >= deadline) {
			throw new IllegalStateException("Client smoke guard failed at " + phase + " screen=" + game.screen);
		}
		if (game.getOverlay() != null) return;
		if (peer != null) {
			tickPeer(game);
			return;
		}
		switch (phase) {
			case TITLE -> {
				if (!game.isGameLoadFinished() || !(game.screen instanceof TitleScreen)) return;
				var expected = Path.of(System.getProperty("containment.smokeDir")).toAbsolutePath().normalize();
				if (!game.gameDirectory.toPath().toAbsolutePath().normalize().equals(expected) || ModList.get().isLoaded("lobecorp")) {
					throw new IllegalStateException("Unexpected client identity");
				}
				LOGGER.info("SMOKE title hidden=true pid={} directory={}", ProcessHandle.current().pid(), expected);
				phase = Phase.CREATE;
				CreateWorldScreen.testWorld(game, () -> { throw new IllegalStateException("Cancelled test world"); });
			}
			case CREATE -> {
				if (!(game.screen instanceof CreateWorldScreen screen)) return;
				phase = Phase.JOIN;
				screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
			}
			case JOIN -> {
				if (game.screen instanceof ConfirmScreen warning && game.level == null && !confirmedTestDimension
						&& warning.getTitle().equals(Component.translatable("selectWorld.warning.experimental.title"))) {
					var confirm = warning.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
							.filter(button -> CommonComponents.GUI_YES.equals(button.getMessage())).findFirst().orElseThrow();
					if (!confirm.isActive()) return;
					confirmedTestDimension = true;
					LOGGER.info("SMOKE confirmed experimental dimensions for fresh test world");
					confirm.onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
					return;
				}
				var server = game.getSingleplayerServer();
				if (game.player == null || game.level == null || game.screen != null || server == null) return;
				LOGGER.info("SMOKE joined dimension={}", game.level.dimension());
				checkWorldVisuals(game);
				var supervisor = game.player.getUUID();
				parent = server.submit(() -> {
					var player = Objects.requireNonNull(server.getPlayerList().getPlayer(supervisor));
					var level = player.level();
					var root = VirtualSpace.of(level).spawn(LcTransform.identity(), 600, VirtualSpace.whilePresent(level, player), node -> true);
					root.moveTo(player.position());
					root.attach(LcTransform.identity(), 600, node -> true).track(VIRTUAL, 16);
					return root;
				});
				sweeper = server.submit(() -> specimen(Objects.requireNonNull(server.getPlayerList().getPlayer(supervisor)), "sweeper", 0));
				violet = server.submit(() -> {
					var player = Objects.requireNonNull(server.getPlayerList().getPlayer(supervisor));
					return new int[]{specimen(player, "fruit_of_understanding", -3), specimen(player, "grant_us_love", 3)};
				});
				if (Boolean.getBoolean("containment.smokeContent")) {
					var id = game.player.getUUID();
					entities = server.submit(() -> {
						var player = Objects.requireNonNull(server.getPlayerList().getPlayer(id));
						for (var virtue : VirtueType.values()) Virtues.setPoints(player, virtue, 85);
						player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(BuiltInRegistries.ITEM.getOptional(EQUIPMENT).orElseThrow()));
						if (ModList.get().isLoaded("ego_curios")) CurioProbe.equip(player);
						var start = player.blockPosition().south(4);
						long tick = player.level().getGameTime();
						ChallengeWaves.publish(player, List.of(new HordeWave(UUID.randomUUID(), player.level().dimension().identifier(),
								start, start.south(5), start.south(5).east(5), 8, tick, tick + 400)));
						return new int[]{specimen(player, "training_rabbits", -1), specimen(player, "the_queen_of_hatred", 1)};
					});
				}
				phase = Phase.TRACK;
			}
			case TRACK -> {
				if (!parent.isDone() || game.player == null) return;
				if (++frames > 240) throw new IllegalStateException("Virtual tracking failed at step " + trackingStep);
				var node = parent.join();
				boolean visible = VirtualSpace.views(game.player).stream().anyMatch(view -> view.type().equals(VIRTUAL));
				if (visible != (trackingStep % 2 == 0)) return;
				var server = Objects.requireNonNull(game.getSingleplayerServer());
				var position = game.player.position();
				switch (trackingStep++) {
					case 0 -> server.execute(() -> node.moveTo(position.add(32, 0, 0)));
					case 1 -> server.execute(() -> node.moveTo(position));
					case 2 -> server.execute(node::close);
					default -> {
						LOGGER.info("SMOKE virtual child tracked, left range, re-entered and closed with parent");
						parent = null;
						frames = 0;
						phase = Phase.CONTENT;
					}
				}
			}
			case CONTENT -> {
				if (!sweeper.isDone() || game.level == null || !(game.level.getEntity(sweeper.join()) instanceof Mob participant)) return;
				var renderer = game.getEntityRenderDispatcher().getRenderer(participant).getClass().getSimpleName();
				var expected = ModList.get().isLoaded("geckolib") ? "AnimatedSweeperRenderer" : "SweeperRenderer";
				if (!expected.equals(renderer)) throw new IllegalStateException("Wrong sweeper renderer: " + renderer);
				if (!violet.isDone()) return;
				for (int id : violet.join()) {
					if (!(game.level.getEntity(id) instanceof Mob mob)) return;
					if (!game.getEntityRenderDispatcher().getRenderer(mob).getClass().getSimpleName().equals(expected)) {
						throw new IllegalStateException("Wrong violet renderer");
					}
				}
				if (entities != null) {
					if (!entities.isDone() || game.level == null || game.player == null) return;
					for (int id : entities.join()) if (!(game.level.getEntity(id) instanceof Mob)) return;
					if (!EQUIPMENT.equals(BuiltInRegistries.ITEM.getKey(game.player.getMainHandItem().getItem())) || ++frames < 30) return;
					if (frames > 350) throw new IllegalStateException("No GPU wave or stale challenge snapshot");
					if (!waveDrawn) {
						if (ChallengeDisplay.submitted() != 24) return;
						if (reload == null) {
							var model = Identifier.parse("lobecorp:entity/sweeper_a");
							visual = new HordeVisualDefinition(model, model, "run", GeoAssets.texture(model));
							secondBatch = new HordeBatch(visual);
							if (!secondBatch.prepare()) throw new IllegalStateException("Shared mesh was not ready");
							reload = game.reloadResourcePacks();
							frames = 0;
							return;
						}
						if (!reload.isDone()) return;
						reload.join();
						var mesh = Objects.requireNonNull(HordeMeshCache.ready(visual));
						secondBatch.close();
						if (!secondBatch.prepare()) throw new IllegalStateException("Stale batch evicted reloaded mesh");
						secondBatch.close();
						secondBatch = null;
						if (HordeMeshCache.ready(visual) != mesh) throw new IllegalStateException("Shared mesh evicted too early");
						waveDrawn = true;
						var server = Objects.requireNonNull(game.getSingleplayerServer());
						var owner = game.player.getUUID();
						server.execute(() -> ChallengeWaves.publish(Objects.requireNonNull(server.getPlayerList().getPlayer(owner)), List.of()));
						return;
					}
					if (!ChallengeWaves.current(game.player).isEmpty() || ChallengeDisplay.submitted() != 0) return;
					if (HordeMeshCache.ready(visual) != null) throw new IllegalStateException("Mesh retained after final close");
					LOGGER.info("SMOKE shared mesh survived stale and sibling close, released after final close");
					LOGGER.info("SMOKE synchronized bent route, drew 24 GPU instances across resource reload and released wave");
					LOGGER.info("SMOKE received both specimens and held item");
					frames = 0;
				}
				LOGGER.info("SMOKE sweeper renderer={}", renderer);
				LOGGER.info("SMOKE both violet entity renderers resolved");
				if (entities != null && ModList.get().isLoaded("ego_curios")) {
					if (!CurioProbe.equipped(game.player)) return;
					game.player.setXRot(-60);
					phase = Phase.BACK;
				} else openCamera();
			}
			case BACK -> {
				if (++frames == 5) KeyMapping.click(game.options.keyAttack.getDefaultKey());
				var active = CurioProbe.animating(Objects.requireNonNull(game.player));
				motionReceived |= active;
				if (frames > 120) throw new IllegalStateException("Back motion missing or not cleared");
				if (!motionReceived || active) return;
				if (backHit == null) {
					var server = Objects.requireNonNull(game.getSingleplayerServer());
					int target = sweeper.join();
					backHit = server.submit(() -> server.overworld().getEntity(target) instanceof Mob mob
							&& mob.getPersistentData().contains("containment:rationality"));
				}
				if (!backHit.isDone()) return;
				if (!backHit.join()) throw new IllegalStateException("Back companion did not resolve contact");
				LOGGER.info("SMOKE charm 21/24/21 and back contact verified, motion synced and cleared");
				openCamera();
			}
			case CAMERA -> {
				if (!(game.screen instanceof ConductorScreen screen) || !screen.active() || ++frames < 30) return;
				var camera = game.gameRenderer.getMainCamera();
				if (!camera.isDetached() || Math.abs(camera.xRot() - 58) > 0.01) throw new IllegalStateException("Camera not aligned");
				if (((ConductorAccess) game.screen).smoke$token().equals(new UUID(0, 0))) return;
				LOGGER.info("SMOKE conductor detached={} pitch={} response=true", camera.isDetached(), camera.xRot());
				if (entities != null) {
					if (((ConductorAccess) game.screen).smoke$members().size() != 1) throw new IllegalStateException("Unexpected test roster");
					screen.mouseClicked(new MouseButtonEvent(15, 34, new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0)), false);
					phase = Phase.SKILL;
					frames = 0;
					return;
				}
				phase = Phase.RETURN;
				screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_K, 0, 0));
			}
			case SKILL -> {
				if (++frames > 120) throw new IllegalStateException("No skill response");
				var skills = ((ConductorAccess) game.screen).smoke$skills();
				if (skills.isEmpty()) return;
				var guard = skills.stream().filter(skill -> skill.id().equals(GUARD)).findFirst().orElseThrow();
				if (guard.targeted() || guard.remainingTicks() != 0) throw new IllegalStateException("Invalid guard offer");
				game.screen.mouseClicked(new MouseButtonEvent(game.screen.width - 20, 34 + 20 * skills.indexOf(guard),
						new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0)), false);
				phase = Phase.EFFECT;
				frames = 0;
			}
			case EFFECT -> {
				if (++frames > 120) throw new IllegalStateException("No skill effect");
				if (frames < 25 || ((ConductorAccess) game.screen).smoke$skills().stream()
						.noneMatch(skill -> skill.id().equals(GUARD) && skill.remainingTicks() > 0)) return;
				if (applied == null) {
					var server = Objects.requireNonNull(game.getSingleplayerServer());
					int queen = entities.join()[1];
					applied = server.submit(() -> server.overworld().getEntity(queen) instanceof Mob mob
							&& mob.hasEffect(BuiltInRegistries.MOB_EFFECT.get(Identifier.parse("lobecorp:queen_damage_reduction")).orElseThrow()));
				}
				if (!applied.isDone()) return;
				if (!applied.join()) throw new IllegalStateException("Server did not apply guard");
				LOGGER.info("SMOKE selected member, cast guard and verified server effect and cooldown");
				phase = Phase.RETURN;
				game.screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_K, 0, 0));
			}
			case RETURN -> {
				if (game.screen != null || game.gameRenderer.getMainCamera().isDetached()) return;
				if (entities != null) {
					var server = Objects.requireNonNull(game.getSingleplayerServer());
					var id = Objects.requireNonNull(game.player).getUUID();
					server.execute(() -> Objects.requireNonNull(server.getPlayerList().getPlayer(id)).setItemInHand(InteractionHand.MAIN_HAND,
							new ItemStack(BuiltInRegistries.ITEM.getOptional(MIMICRY).orElseThrow())));
					frames = 0;
					phase = Phase.EQUIP;
					return;
				}
				prepareCan(game);
			}
			case EQUIP -> {
				if (++frames > 100) throw new IllegalStateException("Test equipment did not synchronize");
				if (game.player == null || !MIMICRY.equals(BuiltInRegistries.ITEM.getKey(game.player.getMainHandItem().getItem()))) return;
				game.player.setXRot(-30);
				if (frames < 8) return;
				game.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				KeyMapping.click(game.options.keyAttack.getDefaultKey());
				frames = 0;
				phase = Phase.CUT;
			}
			case CUT -> {
				if (cuts == 1 && !replaced) {
					replaced = true;
					var server = Objects.requireNonNull(game.getSingleplayerServer());
					var id = Objects.requireNonNull(game.player).getUUID();
					server.execute(() -> Objects.requireNonNull(server.getPlayerList().getPlayer(id)).setItemInHand(InteractionHand.MAIN_HAND,
							new ItemStack(BuiltInRegistries.ITEM.getOptional(MIMICRY).orElseThrow())));
				}
				if (++frames < 40) return;
				game.options.setCameraType(CameraType.FIRST_PERSON);
				if (!poseSeen || !poseCleared) throw new IllegalStateException("Player pose seen=" + poseSeen + " cleared=" + poseCleared);
				LOGGER.info("SMOKE held pose matched physical hand and cleared after replacement");
				if (cuts != 1) throw new IllegalStateException("Expected one cut event but received " + cuts);
				LOGGER.info("SMOKE received one signed distance cut from the server action");
				phase = Phase.HAND;
				frames = 0;
			}
			case HAND -> {
				if (++frames == 8) KeyMapping.click(game.options.keyAttack.getDefaultKey());
				if (frames > 100) throw new IllegalStateException("First person submission=" + handSubmitted + " restored=" + vanillaRestored);
				if (!vanillaRestored) return;
				LOGGER.info("SMOKE first person animated hand submitted and returned to vanilla");
				var server = Objects.requireNonNull(game.getSingleplayerServer());
				int member = entities.join()[1];
				applied = server.submit(() -> server.overworld().getEntity(member) instanceof Mob queen
						&& queen instanceof CommandSkills skills
						&& skills.commandSkill(Identifier.parse("lobecorp:the_queen_of_hatred_spin"), queen));
				frames = 0;
				phase = Phase.STARS;
			}
			case STARS -> {
				if (++frames > 100) throw new IllegalStateException("No star render state");
				if (!applied.isDone()) return;
				if (!applied.join()) throw new IllegalStateException("Queen rejected spin");
				if (!starRendered) return;
				LOGGER.info("SMOKE received magic star render state after queen spin");
				var server = Objects.requireNonNull(game.getSingleplayerServer());
				int[] members = entities.join();
				int participant = sweeper.join();
				server.execute(() -> {
					for (int id : members) {
						var entity = server.overworld().getEntity(id);
						if (entity != null) entity.discard();
					}
					var mob = server.overworld().getEntity(participant);
					if (mob != null) mob.discard();
				});
				frames = 0;
				phase = Phase.RETIRE;
			}
			case RETIRE -> {
				if (++frames > 100) throw new IllegalStateException("Test entity removal did not synchronize");
				if (game.level == null || game.level.getEntity(sweeper.join()) != null) return;
				for (int id : entities.join()) if (game.level.getEntity(id) != null) return;
				LOGGER.info("SMOKE synchronized removal of animated test entities before disconnect");
				prepareCan(game);
			}
			case CAN -> {
				if (++frames > 100) throw new IllegalStateException("Can did not synchronize");
				if (game.player == null || !CAN.equals(BuiltInRegistries.ITEM.getKey(game.player.getMainHandItem().getItem()))) return;
				game.options.keyUse.setDown(true);
				frames = 0;
				phase = Phase.DRINK;
			}
			case DRINK -> {
				if (++frames > 120 || game.player == null) throw new IllegalStateException("Can use did not complete");
				if (game.player.isUsingItem()) {
					if (game.player.getTicksUsingItem() >= 72) drinking = true;
					if (drinking && game.player.getTicksUsingItem() < 10) game.options.keyUse.setDown(false);
					return;
				}
				if (!drinking) return;
				game.options.keyUse.setDown(false);
				if (canAnimated != ModList.get().isLoaded("geckolib")) throw new IllegalStateException("Unexpected can renderer");
				LOGGER.info("SMOKE can used, animated hand={}", canAnimated);
				phase = Phase.SAVE;
				game.disconnectFromWorld(Component.literal("Smoke test complete"));
			}
			case SAVE -> {
				if (game.level != null || game.getSingleplayerServer() != null || !(game.screen instanceof TitleScreen)) return;
				phase = Phase.DONE;
				LOGGER.info("SMOKE saved and disconnected hidden=true grabbed=false");
				game.stop();
			}
			case DONE -> {}
		}
	}

	private void prepareCan(Minecraft game) {
		var server = Objects.requireNonNull(game.getSingleplayerServer());
		var owner = Objects.requireNonNull(game.player).getUUID();
		server.execute(() -> Objects.requireNonNull(server.getPlayerList().getPlayer(owner)).setItemInHand(InteractionHand.MAIN_HAND,
				new ItemStack(BuiltInRegistries.ITEM.getOptional(CAN).orElseThrow())));
		game.player.setXRot(-70);
		frames = 0;
		phase = Phase.CAN;
	}

	private void tickPeer(Minecraft game) {
		if (phase == Phase.SAVE) {
			if (game.level != null || game.getConnection() != null) return;
			phase = Phase.DONE;
			LOGGER.info("PEERS {} disconnected hidden=true grabbed=false", peer);
			game.stop();
			return;
		}
		if (game.player == null || game.level == null || game.getConnection() == null) return;
		if (phase == Phase.TITLE) {
			if (game.screen != null || game.level.players().size() < 2) return;
			if (!game.gameDirectory.toPath().toAbsolutePath().normalize().equals(Path.of(System.getProperty("containment.smokeDir")))
					|| game.getSingleplayerServer() != null || ModList.get().isLoaded("lobecorp")
					|| !peer.equals(game.player.getGameProfile().name())
					|| !(game.getConnection().getConnection().getRemoteAddress() instanceof InetSocketAddress address)
					|| !address.getAddress().isLoopbackAddress() || address.getPort() != Integer.getInteger("containment.peerPort")) {
				throw new IllegalStateException("Wrong peer identity");
			}
			openCamera();
			return;
		}
		if (!(game.screen instanceof ConductorScreen screen) || !screen.active()) return;
		var response = (ConductorAccess) game.screen;
		if (response.smoke$members().isEmpty()) return;
		var expected = UUID.nameUUIDFromBytes(("employee/" + game.player.getUUID()).getBytes(StandardCharsets.UTF_8));
		if (!response.smoke$members().equals(List.of(expected)) || response.smoke$token().equals(new UUID(0, 0))) {
			throw new IllegalStateException("Unexpected supervisor roster");
		}
		if (++frames < 60) return;
		LOGGER.info("PEERS {} exclusive roster verified", peer);
		screen.onClose();
		phase = Phase.SAVE;
		game.level.disconnect(Component.literal("Peer test complete"));
		game.disconnect(new TitleScreen(), false);
	}

	private void openCamera() {
		frames = 0;
		var mapping = Objects.requireNonNull(KeyMapping.get("key.lobecorp.conductor.toggle"));
		KeyMapping.click(mapping.getDefaultKey());
		phase = Phase.CAMERA;
	}

	private enum Phase { TITLE, CREATE, JOIN, TRACK, CONTENT, BACK, CAMERA, SKILL, EFFECT, RETURN, EQUIP, CUT, HAND, STARS, RETIRE, CAN, DRINK, SAVE, DONE }
}
