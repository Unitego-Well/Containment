package org.unitego.containment;

import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = Containment.ID, value = Dist.CLIENT)
public final class EmployeeRenderer extends MobRenderer<Employee, VillagerRenderState, VillagerModel> {
	private static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/entity/villager/villager.png");

	@SubscribeEvent
	public static void register(EntityRenderersEvent.RegisterRenderers event) {
		if (!Containment.STANDALONE) return;
		event.registerEntityRenderer(Employees.TYPE.get(), EmployeeRenderer::new);
		if (ModList.get().isLoaded("geckolib")) AnimatedSweeperRenderer.register(event);
		else {
			event.registerEntityRenderer(Sweeper.TYPE.get(), SweeperRenderer::new);
			event.registerEntityRenderer(Violet.FRUIT.get(), SweeperRenderer::new);
			event.registerEntityRenderer(Violet.SHRINE.get(), SweeperRenderer::new);
		}
		event.registerEntityRenderer(EggShell.TYPE.get(), context -> new ThrownItemRenderer<>(context, 1.2F, false));
	}

	private EmployeeRenderer(EntityRendererProvider.Context context) {
		super(context, new VillagerModel(context.bakeLayer(ModelLayers.VILLAGER)), 0.5F);
	}

	@Override public VillagerRenderState createRenderState() { return new VillagerRenderState(); }
	@Override public Identifier getTextureLocation(VillagerRenderState state) { return TEXTURE; }
}
