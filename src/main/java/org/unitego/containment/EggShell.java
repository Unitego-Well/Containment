package org.unitego.containment;

import net.minecraft.core.UUIDUtil;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.UUID;

final class EggShell extends Entity implements ItemSupplier {
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<EggShell>> TYPE = TYPES.registerEntityType(
			"abnormality_egg_shell", EggShell::new, MobCategory.MISC, builder -> builder.sized(0.75F, 0.85F).fireImmune());
	private UUID facility;
	private UUID specimen;
	private Identifier species;
	private long version;
	private long expires;
	private boolean wild;

	static void init(IEventBus bus) { TYPES.register(bus); }

	private EggShell(EntityType<EggShell> type, Level level) {
		super(type, level);
		setNoGravity(true);
		setInvulnerable(true);
	}

	void bind(UUID specimen, WildClaims.Claim claim) {
		this.specimen = specimen;
		facility = claim.facility();
		species = claim.species();
		version = claim.version();
		expires = claim.expires();
		wild = claim.region().isPresent();
	}

	private WildClaims.Claim resolve(ServerLevel level) {
		var server = level.getServer();
		var current = WildClaims.get(server).find(specimen, server.overworld().getGameTime());
		return matches(specimen, current) ? current : null;
	}

	boolean matches(UUID expected, WildClaims.Claim current) {
		return current != null && expected.equals(specimen) && current.shell() && current.entity().equals(getUUID())
				&& current.facility().equals(facility) && current.species().equals(species)
				&& current.region().isPresent() == wild && current.expires() == expires
				&& (version == 0 || current.version() == version);
	}

	@Override public ItemStack getItem() { return new ItemStack(FacilityBlocks.EGG.get()); }
	@Override public boolean isPickable() { return !isRemoved(); }
	@Override public boolean hurtServer(ServerLevel level, DamageSource source, float damage) { return false; }
	@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}

	@Override public void tick() {
		super.tick();
		setDeltaMovement(Vec3.ZERO);
		if (level() instanceof ServerLevel level && (tickCount == 1 || tickCount % 20 == 0) && resolve(level) == null) discard();
	}

	@Override public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
		if (!player.getItemInHand(hand).is(FacilityBlocks.ENCAPSULATOR.get())) return InteractionResult.PASS;
		if (!(player instanceof ServerPlayer actor)) return InteractionResult.SUCCESS;
		if (isRemoved() || !actor.isAlive() || actor.isSpectator() || actor.level() != level() || actor.distanceToSqr(this) > 36) return InteractionResult.FAIL;
		var claim = resolve(actor.level());
		int slot = actor.getInventory().getFreeSlot();
		if (slot < 0 || claim == null) return InteractionResult.FAIL;
		var server = actor.level().getServer();
		var ledger = FacilityLedger.get(server);
		var intake = ledger.intake(actor.getUUID(), facility);
		if (intake == null) {
			var legacy = LegacyFacilities.read(server);
			if (legacy == null || !legacy.importAccount(server, facility, actor.getUUID())) return InteractionResult.FAIL;
			intake = ledger.intake(actor.getUUID(), facility);
		}
		var egg = new Intake.Egg(species, specimen, claim.version() + 1, false,
				claim.origin().map(StationNode.Link::position), claim.origin().map(StationNode.Link::unit));
		var stack = getItem();
		stack.set(FacilityBlocks.TOKEN.get(), egg);
		if (intake == null || !intake.admit(egg)) return InteractionResult.FAIL;
		if (!WildClaims.get(server).remove(specimen, claim)) {
			intake.consume(egg);
			return InteractionResult.FAIL;
		}
		ledger.setDirty();
		actor.getInventory().setItem(slot, stack);
		actor.getInventory().setChanged();
		discard();
		return InteractionResult.SUCCESS;
	}

	@Override protected void readAdditionalSaveData(ValueInput input) {
		facility = input.read("facility_id", UUIDUtil.CODEC).orElse(null);
		specimen = input.read("specimen_id", UUIDUtil.CODEC).orElse(null);
		species = input.read("definition", Identifier.CODEC).orElse(null);
		version = input.getLongOr("claim_version", 0);
		expires = input.getLongOr("expire_game_time", 0);
		wild = input.getBooleanOr("wild_source", false);
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		output.storeNullable("facility_id", UUIDUtil.CODEC, facility);
		output.storeNullable("specimen_id", UUIDUtil.CODEC, specimen);
		output.storeNullable("definition", Identifier.CODEC, species);
		output.putLong("claim_version", version);
		output.putLong("expire_game_time", expires);
		output.putBoolean("wild_source", wild);
	}
}
