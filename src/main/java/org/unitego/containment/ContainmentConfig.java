package org.unitego.containment;

import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.ModConfigSpec;

final class ContainmentConfig {
	private static final ModConfigSpec.Builder RULES = new ModConfigSpec.Builder().push("containment");
	private static final ModConfigSpec.IntValue WILD_REGION_WIDTH = RULES.defineInRange("wild_region_width", 256, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue WILD_SHELL_TIMEOUT = RULES.defineInRange("wild_shell_timeout", 12000, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue FACILITY_CAPACITY = RULES.defineInRange("facility_capacity", 24, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue SUPERVISOR_CAPACITY = RULES.defineInRange("supervisor_capacity", 48, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue MIGRATION_COOLDOWN = RULES.defineInRange("migration_cooldown", 1200, 0, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue MIN_WIDTH = RULES.defineInRange("min_room_width", 5, 1, 32);
	private static final ModConfigSpec.IntValue MIN_LENGTH = RULES.defineInRange("min_room_length", 5, 1, 32);
	private static final ModConfigSpec.IntValue MIN_HEIGHT = RULES.defineInRange("min_room_height", 4, 1, 32);
	private static final ModConfigSpec.IntValue MAX_WIDTH = RULES.defineInRange("max_room_width", 15, 1, 32);
	private static final ModConfigSpec.IntValue MAX_LENGTH = RULES.defineInRange("max_room_length", 15, 1, 32);
	private static final ModConfigSpec.IntValue MAX_HEIGHT = RULES.defineInRange("max_room_height", 10, 1, 32);
	private static final ModConfigSpec.DoubleValue DEATH_ATTRIBUTE_PENALTY =
			RULES.defineInRange("death_attribute_penalty", 0.0, 0.0, 1.0);
	private static final ModConfigSpec.IntValue EMERGENCY_SETTLED_ENERGY_PENALTY =
			RULES.defineInRange("emergency_settled_energy_penalty", 0, 0, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue MELTDOWN_INTERVAL_TICKS = RULES.defineInRange("meltdown_interval_ticks", 2400, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue MELTDOWN_DURATION_TICKS = RULES.defineInRange("meltdown_duration_ticks", 1200, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue MELTDOWN_ENERGY_PENALTY = RULES.defineInRange("meltdown_energy_penalty", 10, 0, Integer.MAX_VALUE);
	private static final ModConfigSpec.IntValue EXTRACTION_COST = RULES.defineInRange("extraction_cost", 30, 0, Integer.MAX_VALUE);
	private static final ModConfigSpec.BooleanValue ENABLE_MELTDOWN_ORDEALS = RULES.define("enable_meltdown_ordeals", false);
	private static final ModConfigSpec.IntValue ORDEAL_MELTDOWN_THRESHOLD = RULES.defineInRange("ordeal_meltdown_threshold", 3, 1, Integer.MAX_VALUE);
	private static final ModConfigSpec.BooleanValue AUTO_RECONTAIN = RULES.define("auto_recontain", false);
	static final ModConfigSpec SPEC = RULES.pop().build();

	private static <T> T read(ModConfigSpec.ConfigValue<T> setting) {
		return SPEC.isLoaded() ? setting.get() : setting.getDefault();
	}

	static int facilityCapacity() { return read(FACILITY_CAPACITY); }
	static int supervisorCapacity() { return read(SUPERVISOR_CAPACITY); }
	static int migrationCooldown() { return read(MIGRATION_COOLDOWN); }
	static double deathAttributePenalty() { return read(DEATH_ATTRIBUTE_PENALTY); }
	static int emergencySettledEnergyPenalty() { return read(EMERGENCY_SETTLED_ENERGY_PENALTY); }
	static int meltdownInterval() { return read(MELTDOWN_INTERVAL_TICKS); }
	static int meltdownDuration() { return read(MELTDOWN_DURATION_TICKS); }
	static int meltdownPenalty() { return read(MELTDOWN_ENERGY_PENALTY); }
	static int extractionCost() { return read(EXTRACTION_COST); }
	static boolean meltdownOrdeals() { return read(ENABLE_MELTDOWN_ORDEALS); }
	static int ordealThreshold() { return read(ORDEAL_MELTDOWN_THRESHOLD); }
	static boolean autoRecontain() { return read(AUTO_RECONTAIN); }

	static int regionWidth() { return read(WILD_REGION_WIDTH); }

	static long shellExpiry(long now) {
		return Math.addExact(now, read(WILD_SHELL_TIMEOUT));
	}

	static Dimensions dimensions() {
		return new Dimensions(read(MIN_WIDTH), read(MIN_LENGTH), read(MIN_HEIGHT), read(MAX_WIDTH), read(MAX_LENGTH), read(MAX_HEIGHT));
	}

	record Dimensions(int minWidth, int minLength, int minHeight, int maxWidth, int maxLength, int maxHeight) {
		boolean fits(AABB bounds) {
			double x = bounds.getXsize();
			double z = bounds.getZsize();
			return bounds.getYsize() <= maxHeight && (x <= maxWidth && z <= maxLength || z <= maxWidth && x <= maxLength);
		}

		boolean accepts(AABB bounds) {
			double x = bounds.getXsize();
			double z = bounds.getZsize();
			return bounds.getYsize() >= minHeight && bounds.getYsize() <= maxHeight && (matches(x, z) || matches(z, x));
		}

		private boolean matches(double width, double length) {
			return width >= minWidth && width <= maxWidth && length >= minLength && length <= maxLength;
		}
	}
}
