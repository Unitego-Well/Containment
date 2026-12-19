package org.unitego.containment;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.virtue.Virtues;
import org.unitego.seedoflight.api.combat.EquipmentComponents;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Binding;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Context;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent.Phase;
import org.unitego.seedoflight.api.containment.ToolProgram.Mode;

import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
import static net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE;

final class ToolEffects {
	private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(BuiltInRegistries.MOB_EFFECT, "lobecorp");
	private static final DeferredHolder<MobEffect, MobEffect> SKIN = status("skin_prophecy", 0xCAAA91, effect -> effect
			.addAttributeModifier(CombatAttributes.MAX_RATIONALITY, id("effect.skin_prophecy_rationality"), ADD_VALUE, _ -> 10)
			.addAttributeModifier(CombatAttributes.SPIRIT, id("effect.skin_prophecy_spirit"), ADD_VALUE, _ -> 0.25));
	private static final DeferredHolder<MobEffect, MobEffect> HAPPY = status("must_be_happy", 0xF5D76E, effect -> effect
			.addAttributeModifier(Attributes.MAX_HEALTH, id("effect.must_be_happy_health"), ADD_VALUE, _ -> 4)
			.addAttributeModifier(CombatAttributes.MAX_RATIONALITY, id("effect.must_be_happy_rationality"), ADD_VALUE, _ -> 4));
	private static final DeferredHolder<MobEffect, MobEffect> EXHAUSTION = status("happiness_exhaustion", 0x8C7759, effect -> effect
			.addAttributeModifier(CombatAttributes.MAX_RATIONALITY, id("effect.happiness_exhaustion_rationality"), ADD_VALUE, _ -> -4));
	private static final DeferredHolder<MobEffect, MobEffect> ADJUSTMENT = status("behavior_adjustment", 0x78A8C8, effect -> effect
			.addAttributeModifier(Attributes.MOVEMENT_SPEED, id("effect.behavior_adjustment_movement"), ADD_MULTIPLIED_TOTAL, _ -> 0.15)
			.addAttributeModifier(Attributes.ATTACK_SPEED, id("effect.behavior_adjustment_attack"), ADD_MULTIPLIED_TOTAL, _ -> 0.15));
	private static final DeferredHolder<MobEffect, MobEffect> NOTES = status("research_notes", 0x8798AA, effect -> effect
			.addAttributeModifier(CombatAttributes.WORK_SUCCESS, id("effect.notes_success"), ADD_VALUE, _ -> 10)
			.addAttributeModifier(CombatAttributes.WORK_SPEED, id("effect.notes_speed"), ADD_VALUE, _ -> 10));

	private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("lobecorp", path); }

	private static DeferredHolder<MobEffect, MobEffect> status(String name, int color, UnaryOperator<MobEffect> setup) {
		var category = name.equals("happiness_exhaustion") ? MobEffectCategory.HARMFUL : MobEffectCategory.BENEFICIAL;
		return EFFECTS.register(name, () -> setup.apply(new MobEffect(category, color) {}));
	}

	static void init(IEventBus bus) { EFFECTS.register(bus); }

	static void register(GatherToolProgramsEvent event) {
		event.effect(id("skin_prophecy"), Mode.INSTANT, context -> context.actor().addEffect(new MobEffectInstance(SKIN, 1200)));
		event.effect(id("mirror_of_adjustment"), Mode.INSTANT, ToolEffects::rotate);
		event.effect(id("portrait_of_another_world"), Mode.INSTANT, ToolEffects::portrait);
		event.effect(id("old_faith_and_promise"), Mode.INSTANT, ToolEffects::reinforce);
		event.effect(id("backward_clock"), Mode.INSTANT, ToolEffects::rewind);
		event.effect(id("we_can_change_anything"), Mode.CHANNELLED, ToolEffects::convert);
		event.effect(id("you_must_be_happy"), Mode.CHANNELLED, HAPPINESS);
		event.effect(NOTES.getId(), Mode.BORROWED, new BorrowedEffect(NOTES));
		event.effect(ADJUSTMENT.getId(), Mode.BORROWED, new BorrowedEffect(ADJUSTMENT));
	}

	private static final GatherToolProgramsEvent.Effect HAPPINESS = context -> {
		if (context.phase() == Phase.FINISH) context.actor().addEffect(new MobEffectInstance(HAPPY, 1200));
		if (context.phase() == Phase.EXPIRE) exhaust(context.actor());
		return true;
	};

	private static void exhaust(ServerPlayer actor) {
		actor.addEffect(new MobEffectInstance(EXHAUSTION, 200));
	}

	static void expireWithoutSpecimen(ServerPlayer actor, Binding binding) {
		if (binding.effect() == HAPPINESS) exhaust(actor);
	}

	private record BorrowedEffect(DeferredHolder<MobEffect, MobEffect> status) implements GatherToolProgramsEvent.Effect {
		@Override public boolean apply(Context context) {
			if ((context.phase() == Phase.START || context.phase() == Phase.TICK) && context.elapsed() % 10 == 0) {
				context.actor().addEffect(new MobEffectInstance(status, 12, 0, false, false));
			}
			return true;
		}
	}

	static void release(ServerPlayer actor, Binding binding) {
		if (binding.effect() instanceof BorrowedEffect borrowed) actor.removeEffect(borrowed.status());
	}

	private static boolean rotate(Context context) {
		var state = context.specimen().getPersistentData();
		long now = context.actor().level().getGameTime();
		if (now < state.getLongOr("containment:mirror", 0)) return false;
		var points = List.of(CombatAttributes.FORTITUDE, CombatAttributes.PRUDENCE, CombatAttributes.TEMPERANCE, CombatAttributes.JUSTICE)
				.stream().map(attribute -> context.actor().getAttribute(attribute)).toList();
		if (points.contains(null)) return false;
		double last = points.getLast().getBaseValue();
		for (int index = points.size() - 1; index > 0; index--) points.get(index).setBaseValue(points.get(index - 1).getBaseValue());
		points.getFirst().setBaseValue(last);
		Virtues.refresh(context.actor());
		state.putLong("containment:mirror", now + 1200);
		return true;
	}

	private static boolean portrait(Context context) {
		var player = context.actor();
		var staff = Employees.available(player, player.blockPosition(), context.facility());
		if (staff.isEmpty()) return false;
		var state = player.getPersistentData();
		state.store("containment:portrait", UUIDUtil.CODEC, staff.getFirst().getUUID());
		state.putLong("containment:portrait_until", player.level().getGameTime() + 1200);
		return true;
	}

	static LivingEntity recipient(LivingEntity worker, UUID facility) {
		var state = worker.getPersistentData();
		if (state.getLongOr("containment:portrait_until", 0) <= worker.level().getGameTime()) return worker;
		var bonded = state.read("containment:portrait", UUIDUtil.CODEC).orElse(null);
		if (bonded == null || !(worker.level().getEntity(bonded) instanceof Employee employee)
				|| !employee.isAlive() || !employee.serves(worker.getUUID(), facility)) return worker;
		state.remove("containment:portrait");
		state.remove("containment:portrait_until");
		return employee;
	}

	private static boolean reinforce(Context context) {
		var stack = context.actor().getMainHandItem();
		var item = BuiltInRegistries.ITEM.getKey(stack.getItem());
		if (!item.getNamespace().equals("lobecorp") || !item.getPath().endsWith("_weapon")) return false;
		var key = id("equipment.ego_reinforcement");
		var current = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
		int rank = stack.getOrDefault(EquipmentComponents.REINFORCEMENT.get(), current.modifiers().stream()
				.filter(entry -> entry.matches(Attributes.ATTACK_DAMAGE, key)).mapToInt(entry -> (int) entry.modifier().amount()).findFirst().orElse(0));
		if (rank < 0 || rank >= 3) return false;
		int next = context.actor().getRandom().nextDouble() < 0.8 - 0.15 * rank ? rank + 1 : Math.max(0, rank - 1);
		var updated = new ItemAttributeModifiers(current.modifiers().stream().filter(entry -> !entry.matches(Attributes.ATTACK_DAMAGE, key)).toList());
		if (next > 0) updated = updated.withModifierAdded(Attributes.ATTACK_DAMAGE,
				new AttributeModifier(key, next, ADD_VALUE), EquipmentSlotGroup.MAINHAND);
		stack.set(DataComponents.ATTRIBUTE_MODIFIERS, updated);
		if (next == 0) stack.remove(EquipmentComponents.REINFORCEMENT.get());
		else stack.set(EquipmentComponents.REINFORCEMENT.get(), next);
		return true;
	}

	private static boolean rewind(Context context) {
		var state = context.specimen().getPersistentData();
		var server = context.actor().level().getServer();
		long now = server.overworld().getGameTime();
		if (now < state.getLongOr("containment:rewind", 0)) return false;
		int charges = state.getIntOr("containment:charge", 0);
		if (charges >= 3 && !FacilityLedger.get(server).rewind(context.actor().getUUID(), context.facility(), now)) return false;
		state.putInt("containment:charge", charges < 3 ? charges + 1 : 0);
		state.putLong("containment:rewind", now + 200);
		return true;
	}

	private static boolean convert(Context context) {
		if (context.phase() != Phase.TICK || context.elapsed() <= 0 || context.elapsed() % 40 != 0) return true;
		var actor = context.actor();
		float before = actor.getHealth() + actor.getAbsorptionAmount();
		actor.hurtServer(actor.level(), actor.damageSources().generic(), 2);
		if (actor.isAlive() && actor.getHealth() + actor.getAbsorptionAmount() < before) {
			var server = actor.level().getServer();
			FacilityLedger.get(server).convert(actor.getUUID(), context.facility(), FacilitySettings.get(server).conversionEnergy());
		}
		return actor.isAlive();
	}
}
