package com.goodcontent.lineage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** The saved flight can still land if optional substitution evidence is invalid. */
public record SchematicPlacementEvidence(UUID owner, UUID operation, ResourceLocation source, ResourceLocation target) {
    public static SchematicPlacementEvidence read(CompoundTag tag, ResourceLocation launchedBlock) {
        if (!tag.hasUUID("owner") || !tag.hasUUID("operation")) return null;
        var source = id(tag, "source");
        var target = id(tag, "target");
        if (source == null || target == null || source.equals(target) || !target.equals(launchedBlock)) return null;
        return new SchematicPlacementEvidence(tag.getUUID("owner"), tag.getUUID("operation"), source, target);
    }

    private static ResourceLocation id(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_STRING)) return null;
        String value = tag.getString(key);
        if (value.isEmpty()) return null;
        var id = ResourceLocation.tryParse(value);
        return id == null || id.getPath().isEmpty() ? null : id;
    }

    public CompoundTag toTag() {
        var tag = new CompoundTag();
        tag.putUUID("owner", owner);
        tag.putUUID("operation", operation);
        tag.putString("source", source.toString());
        tag.putString("target", target.toString());
        return tag;
    }

    public boolean landed(boolean stateChanged, ResourceLocation actualBlock) {
        return stateChanged && target.equals(actualBlock);
    }
}
