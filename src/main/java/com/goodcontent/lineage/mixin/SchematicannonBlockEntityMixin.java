package com.goodcontent.lineage.mixin;

import com.goodcontent.lineage.SchematicPrinterAccess;
import com.goodcontent.lineage.SchematicSubstitutionFlight;
import com.goodcontent.lineage.SchematicannonRuleSnapshot;
import com.goodcontent.lineage.SchematicannonSubstitutionAccess;
import com.goodcontent.lineage.SchematicannonSubstitutions;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.simibubi.create.foundation.utility.BlockHelper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SchematicannonBlockEntity.class, remap = false)
public abstract class SchematicannonBlockEntityMixin implements SchematicannonSubstitutionAccess {
    @Unique private static final String WORLD_LIFECYCLE_MANAGER_RULES = "WorldLifecycleManagerSubstitutions";
    @Unique private final LinkedHashMap<ResourceLocation, SchematicannonRuleSnapshot.Rule> worldLifecycleManager$rules = new LinkedHashMap<>();
    @Unique private Tag worldLifecycleManager$unrecognizedRules;
    @Unique private SchematicannonSubstitutions.Attempt worldLifecycleManager$attempt;
    @Unique private boolean worldLifecycleManager$paid;
    @Unique private long worldLifecycleManager$checkedMaterialsAt = Long.MIN_VALUE;
    @Shadow public SchematicPrinter printer;
    @Shadow protected abstract boolean grabItemsFromAttachedInventories(ItemRequirement.StackRequirement requirement, boolean simulate);

    @Inject(method = "read", at = @At("RETURN"))
    private void worldLifecycleManager$read(CompoundTag tag, boolean clientPacket, CallbackInfo ci) {
        worldLifecycleManager$rules.clear();
        worldLifecycleManager$unrecognizedRules = null;
        worldLifecycleManager$checkedMaterialsAt = Long.MIN_VALUE;
        Tag raw = tag.get(WORLD_LIFECYCLE_MANAGER_RULES);
        try { worldLifecycleManager$rules.putAll(SchematicannonRuleSnapshot.decode(raw)); }
        catch (IllegalArgumentException rejected) {
            worldLifecycleManager$unrecognizedRules = raw.copy();
            if (!clientPacket) com.goodcontent.lineage.PrestigeMod.LOGGER.warn("Schematicannon substitution data retained but disabled", rejected);
        }
    }

    @Inject(method = "write", at = @At("RETURN"))
    private void worldLifecycleManager$write(CompoundTag tag, boolean clientPacket, CallbackInfo ci) {
        tag.put(WORLD_LIFECYCLE_MANAGER_RULES, worldLifecycleManager$unrecognizedRules != null
                ? worldLifecycleManager$unrecognizedRules.copy() : SchematicannonRuleSnapshot.encode(worldLifecycleManager$rules));
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/cannon/SchematicannonBlockEntity;tickPrinter()V"))
    private void worldLifecycleManager$onePrintAttempt(SchematicannonBlockEntity cannon, Operation<Void> original) {
        try { original.call(cannon); }
        finally { worldLifecycleManager$attempt = null; worldLifecycleManager$paid = false; }
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/SchematicPrinter;getCurrentRequirement()Lcom/simibubi/create/content/schematics/requirement/ItemRequirement;"))
    private ItemRequirement worldLifecycleManager$resolveRequirement(SchematicPrinter printer) {
        ItemRequirement original = printer.getCurrentRequirement();
        if (worldLifecycleManager$rules.isEmpty()) return original;
        ItemRequirement.StackRequirement sourceStack = SchematicannonSubstitutions.simpleRequirement(original);
        if (sourceStack == null) return original;
        SchematicannonBlockEntity cannon = (SchematicannonBlockEntity) (Object) this;
        if (cannon.hasCreativeCrate) return original;
        var sourceState = BlockHelper.setZeroAge(((SchematicPrinterAccess) printer).worldLifecycleManager$currentState());
        ResourceLocation source = BuiltInRegistries.BLOCK.getKey(sourceState.getBlock());
        var rule = worldLifecycleManager$rules.get(source);
        if (rule == null || !SchematicannonSubstitutions.eligible(sourceState) || !BuiltInRegistries.BLOCK.containsKey(rule.target())) return original;
        var replacement = SchematicannonSubstitutions.replacementState(sourceState, BuiltInRegistries.BLOCK.get(rule.target()));
        if (!SchematicannonSubstitutions.eligible(replacement)) return original;
        ItemRequirement requirement = ItemRequirement.of(replacement, null);
        ItemRequirement.StackRequirement charge = SchematicannonSubstitutions.simpleRequirement(requirement);
        if (charge == null) return original;
        long now = cannon.getLevel().getGameTime();
        if (worldLifecycleManager$checkedMaterialsAt == Long.MIN_VALUE || now < worldLifecycleManager$checkedMaterialsAt
                || now - worldLifecycleManager$checkedMaterialsAt >= 20) {
            cannon.updateChecklist(); // Includes inventory discovery. Reserve against a complete native checklist.
            worldLifecycleManager$checkedMaterialsAt = now;
        } else cannon.findInventories();
        if (cannon.checklist.blocksNotLoaded || SchematicannonSubstitutions.canPay(cannon, sourceStack, 0)
                || !SchematicannonSubstitutions.canPay(cannon, charge, SchematicannonSubstitutions.nativeRequirement(cannon, charge.stack.getItem()))) {
            return original;
        }
        worldLifecycleManager$attempt = new SchematicannonSubstitutions.Attempt(printer.getCurrentTarget().immutable(),
                sourceState, replacement, source, rule.target(), charge, rule.author());
        return requirement;
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/SchematicPrinter;shouldPlaceCurrent(Lnet/minecraft/world/level/Level;Lcom/simibubi/create/content/schematics/SchematicPrinter$PlacementPredicate;)Z"))
    private boolean worldLifecycleManager$checkPlacement(SchematicPrinter printer, Level level, SchematicPrinter.PlacementPredicate predicate) {
        var attempt = worldLifecycleManager$attempt;
        if (attempt == null) return printer.shouldPlaceCurrent(level, predicate);
        // Native checks still reject already-correct originals, unloaded targets and unbreakable blocks.
        return printer.shouldPlaceCurrent(level, (pos, original, blockEntity, existing, other, merge) ->
                attempt.matches(pos, original) && blockEntity == null && existing != attempt.placement()
                        && predicate.shouldPlace(pos, attempt.placement(), null, existing, other, false));
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lcom/simibubi/create/content/schematics/cannon/SchematicannonBlockEntity;grabItemsFromAttachedInventories(Lcom/simibubi/create/content/schematics/requirement/ItemRequirement$StackRequirement;Z)Z"))
    private boolean worldLifecycleManager$charge(SchematicannonBlockEntity cannon, ItemRequirement.StackRequirement charge, boolean simulate) {
        var attempt = worldLifecycleManager$attempt;
        if (attempt == null) return grabItemsFromAttachedInventories(charge, simulate);
        var current = BlockHelper.setZeroAge(((SchematicPrinterAccess) printer).worldLifecycleManager$currentState());
        if (simulate || charge != attempt.charge() || !attempt.matches(printer.getCurrentTarget(), current)
                || cannon.checklist.blocksNotLoaded || !SchematicannonSubstitutions.canPay(cannon, charge,
                        SchematicannonSubstitutions.nativeRequirement(cannon, charge.stack.getItem()))) return false;
        // Count and pay exactly once, before placement; never run a reserve check after extraction.
        return worldLifecycleManager$paid = grabItemsFromAttachedInventories(charge, false);
    }

    @Inject(method = "tickPrinter", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/SchematicPrinter;handleCurrentTarget(Lcom/simibubi/create/content/schematics/SchematicPrinter$BlockTargetHandler;Lcom/simibubi/create/content/schematics/SchematicPrinter$EntityTargetHandler;)V"), cancellable = true)
    private void worldLifecycleManager$pauseUnpaid(CallbackInfo ci) {
        var attempt = worldLifecycleManager$attempt;
        if (attempt == null || worldLifecycleManager$paid) return;
        var cannon = (SchematicannonBlockEntity) (Object) this;
        cannon.missingItem = attempt.charge().stack.copy();
        cannon.state = SchematicannonBlockEntity.State.PAUSED;
        cannon.statusMsg = "missingBlock";
        cannon.sendData();
        ci.cancel(); // No flight, fuel charge or advancement past this target.
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/SchematicPrinter;handleCurrentTarget(Lcom/simibubi/create/content/schematics/SchematicPrinter$BlockTargetHandler;Lcom/simibubi/create/content/schematics/SchematicPrinter$EntityTargetHandler;)V"))
    private void worldLifecycleManager$dispatch(SchematicPrinter printer, SchematicPrinter.BlockTargetHandler block, SchematicPrinter.EntityTargetHandler entity) {
        var attempt = worldLifecycleManager$attempt;
        if (attempt == null) { printer.handleCurrentTarget(block, entity); return; }
        var cannon = (SchematicannonBlockEntity) (Object) this;
        int flights = cannon.flyingBlocks.size();
        printer.handleCurrentTarget((pos, original, data) -> {
            if (attempt.matches(pos, original)) block.handle(pos, attempt.placement(), null);
        }, entity);
        if (attempt.author() == null || cannon.flyingBlocks.size() != flights + 1) return;
        var flight = cannon.flyingBlocks.get(flights);
        if (!flight.target.equals(attempt.position())) return;
        var provenance = new CompoundTag();
        provenance.putUUID("owner", attempt.author()); provenance.putUUID("operation", UUID.randomUUID());
        provenance.putString("source", attempt.source().toString()); provenance.putString("target", attempt.target().toString());
        ((SchematicSubstitutionFlight) flight).worldLifecycleManager$provenance(provenance);
    }

    @Override public Map<ResourceLocation, ResourceLocation> worldLifecycleManager$substitutions() {
        var targets = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        worldLifecycleManager$rules.forEach((source, rule) -> targets.put(source, rule.target()));
        return Map.copyOf(targets);
    }

    @Override public void worldLifecycleManager$setSubstitution(ResourceLocation source, ResourceLocation target, UUID author) {
        worldLifecycleManager$requireEditable();
        if (SchematicannonRuleSnapshot.setMapping(worldLifecycleManager$rules, source, target, author)) {
            worldLifecycleManager$changed();
        }
    }

    @Override public UUID worldLifecycleManager$author(ResourceLocation source) {
        var rule = worldLifecycleManager$rules.get(source);
        return rule == null ? null : rule.author();
    }

    @Override public void worldLifecycleManager$clearSubstitution(ResourceLocation source) {
        worldLifecycleManager$requireEditable();
        if (worldLifecycleManager$rules.remove(source) != null) worldLifecycleManager$changed();
    }

    @Override public void worldLifecycleManager$clearSubstitutions() {
        worldLifecycleManager$requireEditable();
        if (!worldLifecycleManager$rules.isEmpty()) { worldLifecycleManager$rules.clear(); worldLifecycleManager$changed(); }
    }

    @Unique private void worldLifecycleManager$requireEditable() {
        if (worldLifecycleManager$unrecognizedRules != null) throw new IllegalStateException("saved substitution rules need offline review");
    }

    @Unique private void worldLifecycleManager$changed() {
        SchematicannonBlockEntity cannon = (SchematicannonBlockEntity) (Object) this;
        if (cannon.state == SchematicannonBlockEntity.State.RUNNING) {
            cannon.state = SchematicannonBlockEntity.State.PAUSED;
            cannon.statusMsg = "ready";
            cannon.missingItem = ItemStack.EMPTY;
        }
        cannon.setChanged();
        cannon.updateChecklist();
        worldLifecycleManager$checkedMaterialsAt = cannon.getLevel().getGameTime();
        cannon.sendData();
    }
}
