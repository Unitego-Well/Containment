package org.unitego.containment;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.unitego.seedoflight.api.combat.EquipmentComponents;

import java.util.Optional;

record WarpAnchor(Optional<Destination> anchor, Optional<Destination> returnPoint, boolean editable,
                  boolean clearing, Optional<Destination> origin) {
	private static final String CLEARING = "clearing";
	private static final String ORIGIN = "charge_origin";
	static final WarpAnchor EMPTY = new WarpAnchor(Optional.empty(), Optional.empty(), true, false, Optional.empty());
	private static final Codec<WarpAnchor> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			Destination.CODEC.optionalFieldOf("anchor").forGetter(WarpAnchor::anchor),
			Destination.CODEC.optionalFieldOf("return_point").forGetter(WarpAnchor::returnPoint),
			Codec.BOOL.optionalFieldOf("anchor_editable", true).forGetter(WarpAnchor::editable),
			Codec.BOOL.optionalFieldOf(CLEARING, false).forGetter(WarpAnchor::clearing),
			Destination.CODEC.optionalFieldOf(ORIGIN).forGetter(WarpAnchor::origin)
	).apply(fields, WarpAnchor::new));

	record Destination(ResourceKey<Level> dimension, Optional<Location> location) {
		static final Codec<Destination> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(Destination::dimension),
				Location.CODEC.optionalFieldOf("location").forGetter(Destination::location)
		).apply(fields, Destination::new));

		static Destination capture(Entity user) {
			return new Destination(user.level().dimension(), Optional.of(new Location(user.position(), user.getYRot(), user.getXRot())));
		}
	}

	record Location(Vec3 position, float yaw, float pitch) {
		static final Codec<Location> CODEC = RecordCodecBuilder.create(fields -> fields.group(
				Vec3.CODEC.fieldOf("position").forGetter(Location::position),
				Codec.FLOAT.fieldOf("yaw").forGetter(Location::yaw), Codec.FLOAT.fieldOf("pitch").forGetter(Location::pitch)
		).apply(fields, Location::new));
	}

	static WarpAnchor fixed(ResourceKey<Level> dimension) {
		return new WarpAnchor(Optional.of(new Destination(dimension, Optional.empty())), Optional.empty(), false, false, Optional.empty());
	}

	static Optional<WarpAnchor> read(ItemStack stack) {
		var component = stack.get(EquipmentComponents.WARP.get());
		return component == null ? Optional.empty() : CODEC.parse(NbtOps.INSTANCE, component.copyTag()).result();
	}

	static void resetCharge(ItemStack stack) {
		var component = stack.get(EquipmentComponents.WARP.get());
		if (component == null || (!component.contains(CLEARING) && !component.contains(ORIGIN))) return;
		stack.set(EquipmentComponents.WARP.get(), component.update(tag -> {
			tag.remove(CLEARING);
			tag.remove(ORIGIN);
		}));
	}

	CustomData encode() {
		return CustomData.of(CODEC.encodeStart(NbtOps.INSTANCE, this).getOrThrow().asCompound().orElseThrow());
	}

	void write(ItemStack stack) { stack.set(EquipmentComponents.WARP.get(), encode()); }

	WarpAnchor charge(Entity user, boolean clear) {
		var start = !clear && (anchor.isPresent() || returnPoint.isPresent()) ? Optional.of(Destination.capture(user)) : Optional.<Destination>empty();
		return new WarpAnchor(anchor, returnPoint, editable, clear, start);
	}

	boolean moved(Entity user) {
		return origin.isPresent() && (origin.get().dimension() != user.level().dimension() || origin.get().location()
				.map(point -> point.position().distanceToSqr(user.position()) > 1.0e-6).orElse(true));
	}

	WarpAnchor returning(Optional<Destination> point) { return new WarpAnchor(anchor, point, editable, false, Optional.empty()); }
}
