package org.unitego.containment;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.resource.ListenerKey;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Binding;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Context;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Phase;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.ToolProgram.Mode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ToolPrograms extends RuleFiles<ToolProgram> {
	static final ListenerKey<ToolPrograms> KEY = ListenerKey.create(Identifier.fromNamespaceAndPath(Containment.ID, "tool_programs"));
	private final ItemResolver items;
	private Map<Identifier, Binding> effects = Map.of();
	private Map<Identifier, ToolProgram> programs = Map.of();

	ToolPrograms(ItemResolver items) {
		super("tool_programs", ToolProgram.CODEC);
		this.items = items;
	}

	static ToolPrograms current(MinecraftServer server) { return server.getServerResources().managers().getListener(KEY); }
	ToolProgram get(Identifier species) { return programs.get(species); }
	Set<Identifier> species() { return programs.keySet(); }

	@Override
	protected void apply(Map<Identifier, ToolProgram> data, ResourceManager manager, ProfilerFiller profiler) {
		var event = NeoForge.EVENT_BUS.post(new GatherToolProgramsEvent());
		var merged = new HashMap<>(event.defaults());
		merged.putAll(data);
		var bindings = event.effects();
		merged.values().removeIf(rule -> !rule.enabled() || rule.effect().isPresent()
				&& rule.effect().map(bindings::get).filter(binding -> binding.mode() == rule.mode()).isEmpty());
		programs = Map.copyOf(merged);
		effects = bindings;
	}

	boolean held(ServerPlayer actor, StationNode node) {
		var occupied = node.occupancy();
		if (occupied == null || node.claim() == null) return false;
		var ledger = FacilityLedger.get(actor.level().getServer());
		var lease = ledger.toolLeases.get(occupied.specimen());
		return lease != null && lease.matches(this, actor, node, occupied);
	}

	boolean validReceipt(ServerPlayer actor, ItemStack stack) {
		if (!stack.is(FacilityBlocks.LOAN.get())) return false;
		var receipt = stack.get(FacilityBlocks.RECEIPT.get());
		if (receipt == null) return false;
		var lease = FacilityLedger.get(actor.level().getServer()).toolLeases.get(receipt.specimen());
		return lease != null && lease.owner.equals(actor.getUUID()) && receipt.equals(lease.receipt);
	}

	boolean use(ServerPlayer actor, StationNode node, boolean returning) {
		var server = actor.level().getServer();
		var owner = actor.getUUID();
		var ledger = FacilityLedger.get(server);
		var claim = node.claim();
		var occupied = node.occupancy();
		if (!actor.isAlive() || actor.isSpectator() || !owner.equals(node.owner()) || claim == null || occupied == null
				|| !ledger.active(owner, node.facility()) || !occupied.equals(ledger.occupancy(node.facility(), occupied.core().unit()))) return false;
		var rule = get(claim.species());
		var lease = ledger.toolLeases.get(occupied.specimen());
		long now = server.overworld().getGameTime();
		long shift = ledger.shiftRevision(node.facility());
		if (rule == null || returning != (lease != null) || lease != null && (!lease.matches(this, actor, node, occupied)
				|| lease.shift != shift || now <= lease.start || now - lease.start >= rule.duration())) return false;
		var room = FacilityRoom.scan(actor.level(), node);
		if (room == null || room.open() || rule.mode() == Mode.CHANNELLED && !room.inside(actor.blockPosition())) return false;
		var subject = claim.inRoom(actor.level(), room);
		if (subject == null || !occupied.specimen().equals(SpecimenIntake.specimenId(subject))) return false;
		var state = subject.getPersistentData();
		if (state.getLongOr("containment:used", -1) == now) return false;
		state.putLong("containment:used", now);
		var binding = rule.effect().map(effects::get).orElse(null);
		if (!returning && rule.mode() != Mode.INSTANT) {
			BorrowedTool.Receipt receipt = null;
			ItemStack borrowed = ItemStack.EMPTY;
			int slot = -1;
			if (rule.mode() == Mode.BORROWED) {
				slot = actor.getInventory().getFreeSlot();
				var item = items.resolve(FacilityBlocks.LOAN.getId());
				if (slot < 0 || item.isEmpty()) return false;
				long sequence = state.getLongOr("containment:loan", 0);
				if (sequence < 0 || sequence == Long.MAX_VALUE) return false;
				receipt = new BorrowedTool.Receipt(node.facility(), occupied.specimen(), sequence + 1);
				borrowed = new ItemStack(item.get());
				borrowed.set(FacilityBlocks.RECEIPT.get(), receipt);
			}
			var next = new Lease(node, occupied, shift, now, rule, binding, receipt, room);
			if (ledger.toolLeases.putIfAbsent(occupied.specimen(), next) != null) return false;
			if (!invoke(binding, new Context(actor, node.facility(), subject, Phase.START, 0))
					|| ledger.toolLeases.get(occupied.specimen()) != next || !actor.isAlive()
					|| receipt != null && !actor.getInventory().getItem(slot).isEmpty()) {
				next.retire(ledger, actor);
				return false;
			}
			if (receipt != null) {
				state.putLong("containment:loan", receipt.version());
				actor.getInventory().setItem(slot, borrowed);
				actor.getInventory().setChanged();
			}
			return true;
		}
		if (returning && (!lease.checkReceipt(actor, false) || !lease.retire(ledger, actor))) return false;
		if (!invoke(binding, new Context(actor, node.facility(), subject, Phase.FINISH, returning ? now - lease.start : 0))) return false;
		if (rule.heal() > 0) actor.heal(rule.heal());
		ledger.observe(owner, node.facility(), claim.species());
		return true;
	}

	private static boolean invoke(Binding binding, Context context) {
		try {
			return binding == null || binding.effect().apply(context);
		} catch (RuntimeException failure) {
			LogUtils.getLogger().error("Tool effect failed for {} during {}", context.specimen().getUUID(), context.phase(), failure);
			return false;
		}
	}

	void tick(MinecraftServer server) {
		var ledger = FacilityLedger.get(server);
		if (ledger.toolLeases.isEmpty()) return;
		long now = server.overworld().getGameTime();
		for (var lease : List.copyOf(ledger.toolLeases.values())) {
			if (ledger.toolLeases.get(lease.occupied.specimen()) != lease) continue;
			var actor = server.getPlayerList().getPlayer(lease.owner);
			if (actor == null) ledger.toolLeases.remove(lease.occupied.specimen(), lease);
			else if (!lease.maintain(this, ledger, actor, now)) lease.interrupt(this, ledger, actor, now);
		}
	}

	static void depart(LivingEntity entity) {
		if (!(entity instanceof ServerPlayer actor)) return;
		var server = actor.level().getServer();
		var ledger = FacilityLedger.get(server);
		long now = server.overworld().getGameTime();
		for (var lease : List.copyOf(ledger.toolLeases.values())) {
			if (lease.owner.equals(actor.getUUID())) lease.interrupt(current(server), ledger, actor, now);
		}
	}

	final class Lease {
		private final UUID owner;
		private final UUID facility;
		private final RoomOccupancy occupied;
		private final StationNode.Claim claim;
		private final long shift;
		private final long start;
		private final ToolProgram rule;
		private final Binding binding;
		private final BorrowedTool.Receipt receipt;
		private FacilityRoom room;

		private Lease(StationNode node, RoomOccupancy occupied, long shift, long start, ToolProgram rule,
		              Binding binding, BorrowedTool.Receipt receipt, FacilityRoom room) {
			owner = node.owner();
			facility = node.facility();
			claim = node.claim();
			this.occupied = occupied;
			this.shift = shift;
			this.start = start;
			this.rule = rule;
			this.binding = binding;
			this.receipt = receipt;
			this.room = rule.mode() == Mode.CHANNELLED ? room : null;
		}

		private boolean matches(ToolPrograms current, ServerPlayer actor, StationNode node, RoomOccupancy entry) {
			return ToolPrograms.this == current && rule == current.get(claim.species()) && owner.equals(actor.getUUID())
					&& facility.equals(node.facility()) && claim.equals(node.claim()) && occupied.equals(entry);
		}

		private boolean checkReceipt(ServerPlayer actor, boolean remove) {
			if (receipt == null) return true;
			boolean found = false;
			var inventory = actor.getInventory();
			int size = remove ? Math.max(inventory.getContainerSize(), Inventory.INVENTORY_SIZE) : Inventory.INVENTORY_SIZE;
			for (int slot = 0; slot < size; slot++) {
				var stack = inventory.getItem(slot);
				if (!stack.is(FacilityBlocks.LOAN.get()) || !receipt.equals(stack.get(FacilityBlocks.RECEIPT.get()))) continue;
				if (!remove) return true;
				stack.setCount(0);
				found = true;
			}
			if (found) inventory.setChanged();
			return found;
		}

		private LivingEntity subject(ServerPlayer actor) {
			var subject = claim.live(actor.level());
			return subject != null && occupied.specimen().equals(SpecimenIntake.specimenId(subject)) ? subject : null;
		}

		private boolean maintain(ToolPrograms current, FacilityLedger ledger, ServerPlayer actor, long now) {
			long elapsed = now - start;
			if (elapsed < 0 || elapsed >= rule.duration() || !actor.isAlive() || actor.isSpectator()
					|| !ledger.active(owner, facility) || shift != ledger.shiftRevision(facility)
					|| !occupied.equals(ledger.occupancy(facility, occupied.core().unit())) || !checkReceipt(actor, false)) return false;
			var level = actor.level();
			var node = occupied.core().resolve(level, owner);
			if (node == null || !matches(current, actor, node, node.occupancy())) return false;
			var subject = subject(actor);
			if (subject == null) return false;
			if (rule.mode() == Mode.CHANNELLED) {
				if (!room.loaded(level)) return false;
				if (room.doorsChanged(level) || elapsed % 10 == 0 && !room.unchanged(level)) room = FacilityRoom.scan(level, node);
				if (room == null || room.open() || !room.inside(actor.blockPosition()) || !room.inside(subject.blockPosition())) return false;
			}
			return invoke(binding, new Context(actor, facility, subject, Phase.TICK, elapsed));
		}

		private boolean retire(FacilityLedger ledger, ServerPlayer actor) {
			if (!ledger.toolLeases.remove(occupied.specimen(), this)) return false;
			checkReceipt(actor, true);
			if (binding != null && receipt != null && ledger.toolLeases.values().stream().noneMatch(other ->
					owner.equals(other.owner) && rule.effect().equals(other.rule.effect()))) ToolEffects.release(actor, binding);
			return true;
		}

		private void interrupt(ToolPrograms current, FacilityLedger ledger, ServerPlayer actor, long now) {
			if (!retire(ledger, actor) || !actor.isAlive() || current.get(claim.species()) == null) return;
			var subject = subject(actor);
			long elapsed = now - start;
			if (elapsed >= rule.duration() && binding != null) {
				if (subject == null) ToolEffects.expireWithoutSpecimen(actor, binding);
				else invoke(binding, new Context(actor, facility, subject, Phase.EXPIRE, elapsed));
			}
			if (actor.isAlive()) WorkRetaliation.hurt(actor.level(), actor, subject, rule.risk());
		}
	}
}
