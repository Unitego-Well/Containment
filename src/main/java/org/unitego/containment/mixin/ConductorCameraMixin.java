package org.unitego.containment.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.unitego.containment.ConductorScreen;

@Mixin(Camera.class)
public abstract class ConductorCameraMixin {
	@Shadow private boolean detached;
	@Shadow protected abstract void setPosition(Vec3 position);
	@Shadow protected abstract void setRotation(float yaw, float pitch, float roll);

	@Inject(method = "alignWithEntity", at = @At("TAIL"))
	private void containment$align(float partialTick, CallbackInfo callback) {
		if (Minecraft.getInstance().screen instanceof ConductorScreen screen && screen.active()) {
			var view = screen.frame(partialTick);
			setPosition(view.eye());
			setRotation(view.yaw(), view.pitch(), 0);
			detached = true;
		}
	}

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void containment$detach(CameraRenderState state, float partialTick, CallbackInfo callback) {
		if (Minecraft.getInstance().screen instanceof ConductorScreen screen && screen.active()) {
			state.entityRenderState.isPlayer = false;
			state.entityRenderState.isLiving = false;
		}
	}
}
