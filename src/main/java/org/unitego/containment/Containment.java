package org.unitego.containment;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.containment.QueryBlueprintsEvent;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;

@Mod(Containment.ID)
public final class Containment {
	public static final String ID = "containment";

	public Containment(IEventBus bus) {
		if (!ModList.get().isLoaded("lobecorp")) ConductorOrders.init(bus);
		NeoForge.EVENT_BUS.addListener(Containment::reload);
		NeoForge.EVENT_BUS.addListener(Containment::complete);
		NeoForge.EVENT_BUS.addListener((QueryBlueprintsEvent event) ->
				event.resolve(Blueprints.forSpecies(event.server(), event.species())));
	}

	private static void reload(AddServerReloadListenersEvent event) {
		event.addRetainedListener(WorkRewards.KEY, new WorkRewards());
		event.addRetainedListener(Blueprints.KEY, new Blueprints());
	}

	private static void complete(WorkCompletedEvent event) {
		var managers = event.context().level().getServer().getServerResources().managers();
		managers.getListener(WorkRewards.KEY).grant(event);
	}
}
