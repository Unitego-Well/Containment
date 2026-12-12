package org.unitego.smoke.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.unitego.containment.ConductorScreen;

import java.util.UUID;

@Mixin(ConductorScreen.class)
public interface ConductorAccess {
	@Accessor("token") UUID smoke$token();
}
