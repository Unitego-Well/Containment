package org.unitego.containment;

import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.monster.zombie.ZombieModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.ZombieRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.PathfinderMob;

final class SweeperRenderer extends MobRenderer<PathfinderMob, ZombieRenderState, ZombieModel<ZombieRenderState>> {
	private static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/entity/zombie/zombie.png");

	SweeperRenderer(EntityRendererProvider.Context context) {
		super(context, new ZombieModel<>(context.bakeLayer(ModelLayers.ZOMBIE)), 0.5F);
	}

	@Override public ZombieRenderState createRenderState() { return new ZombieRenderState(); }
	@Override public Identifier getTextureLocation(ZombieRenderState state) { return TEXTURE; }
}
