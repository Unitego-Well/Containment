package org.unitego.smoke.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.unitego.containment.ConductorScreen;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;

import java.util.List;
import java.util.UUID;

@Mixin(ConductorScreen.class)
public interface ConductorAccess {
	@Accessor("token") UUID smoke$token();
	@Accessor("members") List<UUID> smoke$members();
	@Accessor("skills") List<Offer> smoke$skills();
}
