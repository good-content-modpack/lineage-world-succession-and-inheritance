package com.goodcontent.lineage.mixin;

import com.goodcontent.lineage.SchematicPlacementEvidence;
import com.goodcontent.lineage.SchematicSubstitutionFlight;
import com.goodcontent.lineage.api.event.SchematicSubstitutionEvent;
import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LaunchedItem.ForBlockState.class, remap = false)
public abstract class SchematicSubstitutionPlacementMixin {
    @Unique private BlockState worldLifecycleManager$before;

    @Inject(method = "place", at = @At("HEAD"))
    private void before(Level world, CallbackInfo ci) {
        var flight = (LaunchedItem.ForBlockState) (Object) this;
        worldLifecycleManager$before = world instanceof ServerLevel ? world.getBlockState(flight.target) : null;
    }

    @Inject(method = "place", at = @At("RETURN"))
    private void placed(Level world, CallbackInfo ci) {
        if (!(world instanceof ServerLevel level)) return;
        var flight = (LaunchedItem.ForBlockState) (Object) this;
        var provenance = (SchematicSubstitutionFlight) this;
        var evidence = SchematicPlacementEvidence.read(provenance.worldLifecycleManager$provenance(),
                BuiltInRegistries.BLOCK.getKey(flight.state.getBlock()));
        var before = worldLifecycleManager$before;
        worldLifecycleManager$before = null;
        if (evidence == null) return;
        provenance.worldLifecycleManager$provenance(new CompoundTag());
        var after = level.getBlockState(flight.target);
        if (!evidence.landed(before != null && !before.equals(after), BuiltInRegistries.BLOCK.getKey(after.getBlock()))) return;
        MinecraftForge.EVENT_BUS.post(new SchematicSubstitutionEvent(level, evidence.owner(), evidence.operation(),
                flight.target, evidence.source().toString(), evidence.target().toString()));
    }
}
