package org.unitego.containment;

import com.google.common.reflect.TypeToken;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import org.unitego.seedoflight.api.animation.PlayerClips;
import org.unitego.seedoflight.api.client.FirstPersonHands;
import org.unitego.seedoflight.api.client.PlayerPoses;

import java.util.List;

@EventBusSubscriber(modid = Containment.ID, value = Dist.CLIENT)
public final class CanRenderer {
	private static final boolean ENABLED = Containment.STANDALONE && ModList.get().isLoaded("geckolib");
	private static FirstPersonHands hands;

	private static boolean drinking(Player player) {
		return player.isUsingItem() && player.getItemInHand(player.getUsedItemHand()).is(Backstreets.CAN.get());
	}

	@SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
		if (ENABLED) hands = new FirstPersonHands(event.getContext());
	}

	@SubscribeEvent public static void hand(RenderHandEvent event) {
		var player = Minecraft.getInstance().player;
		if (hands != null && player != null && drinking(player)) hands.submit(event, player);
	}

	@SubscribeEvent public static void poses(RegisterRenderStateModifiersEvent event) {
		if (!ENABLED) return;
		var clips = new PlayerClips(CanRenderer.class, Identifier.parse("containment:canned_enkephalin"), List.of("canned_enkephalin"));
		event.registerEntityModifier(new TypeToken<AvatarRenderer<?>>() {}, (entity, state) -> {
			if (!(entity instanceof Player player) || !drinking(player)) return;
			var arm = player.getUsedItemHand() == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
			var frame = clips.sample("canned_enkephalin", arm, (player.getTicksUsingItem() + state.partialTick) / 20.0);
			state.setRenderData(PlayerPoses.FRAME, frame);
		});
	}
}
