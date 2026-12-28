package com.goodcontent.lineage;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;

public interface SchematicannonSubstitutionAccess {
    Map<ResourceLocation, ResourceLocation> worldLifecycleManager$substitutions();
    default void worldLifecycleManager$setSubstitution(ResourceLocation source, ResourceLocation target) {
        worldLifecycleManager$setSubstitution(source, target, null);
    }
    void worldLifecycleManager$setSubstitution(ResourceLocation source, ResourceLocation target, java.util.UUID author);
    java.util.UUID worldLifecycleManager$author(ResourceLocation source);
    void worldLifecycleManager$clearSubstitution(ResourceLocation source);
    void worldLifecycleManager$clearSubstitutions();
}
