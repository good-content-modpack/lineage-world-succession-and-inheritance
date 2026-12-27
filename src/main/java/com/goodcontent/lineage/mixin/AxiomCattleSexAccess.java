package com.goodcontent.lineage.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the pinned optional provider's stored sex without its mutating get-or-set API. */
@Pseudo
@Mixin(targets = "mokiyoki.enhancedanimals.entity.EnhancedAnimalAbstract", remap = false)
public interface AxiomCattleSexAccess {
    @Accessor(value = "SEX", remap = false)
    static EntityDataAccessor<Byte> worldAxioms$sex() { throw new AssertionError("Lineage cattle accessor was not applied"); }
}
