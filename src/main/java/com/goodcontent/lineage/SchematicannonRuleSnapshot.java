package com.goodcontent.lineage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** All-or-nothing validation for the owned saved rule list, including author attribution. */
public final class SchematicannonRuleSnapshot {
    public record Rule(ResourceLocation target, UUID author) {}

    private SchematicannonRuleSnapshot() {}

    public static Map<ResourceLocation, Rule> decode(Tag raw) {
        if (raw == null) return Map.of();
        if (!(raw instanceof ListTag list) || list.size() > SchematicannonSubstitutions.MAX_RULES) {
            throw new IllegalArgumentException("unsupported Schematicannon substitution list");
        }
        var rules = new LinkedHashMap<ResourceLocation, Rule>();
        var targets = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        for (Tag entry : list) {
            if (!(entry instanceof CompoundTag row) || !Set.of("Source", "Target", "Author").containsAll(row.getAllKeys())
                    || !row.contains("Source", Tag.TAG_STRING) || !row.contains("Target", Tag.TAG_STRING)
                    || (row.contains("Author") && !row.hasUUID("Author"))) {
                throw new IllegalArgumentException("invalid Schematicannon substitution row");
            }
            ResourceLocation source = ResourceLocation.tryParse(row.getString("Source"));
            ResourceLocation target = ResourceLocation.tryParse(row.getString("Target"));
            if (source == null || target == null || targets.containsKey(source)) {
                throw new IllegalArgumentException("invalid or duplicate Schematicannon substitution source");
            }
            SchematicannonSubstitutions.validateRule(source, target, targets);
            targets.put(source, target);
            rules.put(source, new Rule(target, row.hasUUID("Author") ? row.getUUID("Author") : null));
        }
        return rules;
    }

    public static boolean setMapping(Map<ResourceLocation, Rule> rules, ResourceLocation source, ResourceLocation target, UUID author) {
        Rule previous = rules.get(source);
        if (previous != null && previous.target().equals(target)) return false;
        var targets = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        rules.forEach((id, rule) -> targets.put(id, rule.target()));
        SchematicannonSubstitutions.validateRule(source, target, targets);
        if (previous == null && rules.size() >= SchematicannonSubstitutions.MAX_RULES) {
            throw new IllegalStateException("schematicannon substitution rule limit reached");
        }
        rules.put(source, new Rule(target, author));
        return true;
    }

    public static ListTag encode(Map<ResourceLocation, Rule> rules) {
        ListTag list = new ListTag();
        rules.forEach((source, rule) -> {
            CompoundTag row = new CompoundTag();
            row.putString("Source", source.toString());
            row.putString("Target", rule.target().toString());
            if (rule.author() != null) row.putUUID("Author", rule.author());
            list.add(row);
        });
        return list;
    }
}
