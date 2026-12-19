package org.unitego.containment;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.unitego.containment.conductor.ConductorOrders;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.QueryBlueprintsEvent;
import org.unitego.seedoflight.api.containment.WorkCompletedEvent;

@Mod(Containment.ID)
public final class Containment {
	public static final String ID = "containment";
	static final boolean STANDALONE = !ModList.get().isLoaded("lobecorp");

	public Containment(IEventBus bus, ModContainer container) {
		if (STANDALONE) {
			container.registerConfig(ModConfig.Type.SERVER, ContainmentConfig.SPEC);
			Backstreets.init(bus);
			bus.addListener(WarpAnchorRift::register);
			ToolEffects.init(bus);
			NeoForge.EVENT_BUS.addListener(ToolEffects::register);
			NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> ToolPrograms.depart(event.getEntity()));
			NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> ToolPrograms.depart(event.getEntity()));
			NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (LivingDeathEvent event) -> {
				if (!event.isCanceled()) ToolPrograms.depart(event.getEntity());
			});
			bus.addListener(WorkCue::register);
			bus.addListener(ConductorPanel::register);
			NeoForge.EVENT_BUS.addListener(ConductorPanel::click);
			Employees.init(bus);
			Sweeper.init(bus);
			Violet.init(bus);
			ChallengeWaves.init(bus);
			EggShell.init(bus);
			NeoForge.EVENT_BUS.addListener(WildClaims::removed);
			NeoForge.EVENT_BUS.addListener(IncidentBook::damage);
			NeoForge.EVENT_BUS.addListener(IncidentBook::join);
			NeoForge.EVENT_BUS.addListener(ChallengeCommands::register);
			NeoForge.EVENT_BUS.addListener(Challenges::tick);
			NeoForge.EVENT_BUS.addListener(Sweeper::drops);
			NeoForge.EVENT_BUS.addListener(Sweeper::absorb);
			NeoForge.EVENT_BUS.addListener(SweeperAttack::finishTick);
			NeoForge.EVENT_BUS.addListener(SweeperAttack::unload);
			NeoForge.EVENT_BUS.addListener(ContainmentField::teleport);
			NeoForge.EVENT_BUS.addListener(ContainmentField::travel);
			NeoForge.EVENT_BUS.addListener(WarpAnchorRift::tracking);
			NeoForge.EVENT_BUS.addListener(SpecimenIntake::drops);
			ConductorOrders.init(bus);
			FacilityBlocks.init(bus);
			NeoForge.EVENT_BUS.addListener(StationDialogs::click);
			NeoForge.EVENT_BUS.addListener((FacilityService.Lookup event) ->
					event.provide(new StandaloneFacilities(event.server())));
			NeoForge.EVENT_BUS.addListener(StandaloneFacilities::tick);
		}
		NeoForge.EVENT_BUS.addListener(Containment::reload);
		NeoForge.EVENT_BUS.addListener(Containment::complete);
		NeoForge.EVENT_BUS.addListener((QueryBlueprintsEvent event) ->
				event.resolve(Blueprints.forSpecies(event.server(), event.species())));
	}

	private static void reload(AddServerReloadListenersEvent event) {
		var items = ItemResolver.from(event.getServerResources().getRegistryLookup());
		event.addRetainedListener(WorkRewards.KEY, new WorkRewards(items));
		event.addRetainedListener(Blueprints.KEY, new Blueprints(items));
		event.addRetainedListener(WorkPrograms.KEY, new WorkPrograms());
		if (STANDALONE) {
			event.addRetainedListener(ToolPrograms.KEY, new ToolPrograms(items));
			event.addRetainedListener(FacilitySettings.KEY, new FacilitySettings());
			event.addRetainedListener(ChallengeSettings.KEY, new ChallengeSettings());
		}
	}

	private static void complete(WorkCompletedEvent event) {
		var managers = event.context().level().getServer().getServerResources().managers();
		managers.getListener(WorkRewards.KEY).grant(event);
	}
}
