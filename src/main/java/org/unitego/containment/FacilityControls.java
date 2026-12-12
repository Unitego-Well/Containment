package org.unitego.containment;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = Containment.ID, value = Dist.CLIENT)
public final class FacilityControls {
	private static KeyMapping work;
	private static KeyMapping conductor;
	private static WorkCue cue;
	private static int remaining;

	@SubscribeEvent
	public static void keys(RegisterKeyMappingsEvent event) {
		if (!Containment.STANDALONE) return;
		var category = new KeyMapping.Category(Identifier.parse("lobecorp:containment"));
		event.registerCategory(category);
		work = new KeyMapping("key.lobecorp.containment.work", GLFW.GLFW_KEY_R, category);
		event.register(work);
		conductor = new KeyMapping("key.lobecorp.conductor.toggle", GLFW.GLFW_KEY_K, category);
		event.register(conductor);
	}

	@SubscribeEvent
	public static void handlers(RegisterClientPayloadHandlersEvent event) {
		if (!Containment.STANDALONE) return;
		event.register(WorkCue.TYPE, (message, context) -> {
			cue = message;
			remaining = 40;
			context.player().sendOverlayMessage(Component.translatable("hud.lobecorp.containment." + message.work().getPath(),
					work.getTranslatedKeyMessage()));
		});
	}

	@SubscribeEvent
	public static void tick(ClientTickEvent.Post event) {
		if (work == null) return;
		var minecraft = Minecraft.getInstance();
		while (conductor.consumeClick()) {
			if (minecraft.player != null && minecraft.screen == null) ClientPacketDistributor.sendToServer(ConductorPanel.Open.REQUEST);
		}
		if (minecraft.player == null || remaining <= 0) cue = null;
		boolean pressed = false;
		while (work.consumeClick()) pressed = true;
		if (cue == null || minecraft.screen != null) return;
		remaining--;
		if (pressed || WorkOpportunity.REPRESSION.equals(cue.work()) && work.isDown() && remaining % 3 == 0) {
			ClientPacketDistributor.sendToServer(cue);
		}
	}
}
