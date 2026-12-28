package com.goodcontent.lineage.mixin;

import com.goodcontent.lineage.SchematicPlacementEvidence;
import com.goodcontent.lineage.SchematicSubstitutionFlight;
import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LaunchedItem.ForBlockState.class, remap = false)
public abstract class SchematicFlightProvenanceMixin implements SchematicSubstitutionFlight {
    @Unique private static final String worldLifecycleManager$KEY = "WorldLifecycleSubstitution";
    @Unique private CompoundTag worldLifecycleManager$provenance = new CompoundTag();

    public void worldLifecycleManager$provenance(CompoundTag tag) {
        var flight = (LaunchedItem.ForBlockState) (Object) this;
        var evidence = flight.state == null ? null : SchematicPlacementEvidence.read(tag, BuiltInRegistries.BLOCK.getKey(flight.state.getBlock()));
        worldLifecycleManager$provenance = evidence == null ? new CompoundTag() : evidence.toTag();
    }

    public CompoundTag worldLifecycleManager$provenance() { return worldLifecycleManager$provenance.copy(); }

    @Inject(method = "serializeNBT", at = @At("RETURN"))
    private void write(CallbackInfoReturnable<CompoundTag> cir) {
        if (!worldLifecycleManager$provenance.isEmpty()) {
            cir.getReturnValue().put(worldLifecycleManager$KEY, worldLifecycleManager$provenance());
        }
    }

    @Inject(method = "readNBT", at = @At("RETURN"))
    private void read(CompoundTag tag, HolderGetter<Block> blocks, CallbackInfo ci) {
        worldLifecycleManager$provenance(tag.getCompound(worldLifecycleManager$KEY));
    }
}
