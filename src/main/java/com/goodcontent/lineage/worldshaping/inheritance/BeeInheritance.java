package com.goodcontent.lineage.worldshaping.inheritance;

import com.accbdd.complicated_bees.bees.Chromosome;
import com.accbdd.complicated_bees.bees.GeneticHelper;
import com.accbdd.complicated_bees.bees.Genome;
import com.accbdd.complicated_bees.bees.Species;
import com.accbdd.complicated_bees.bees.gene.GeneSpecies;
import com.accbdd.complicated_bees.registry.SpeciesRegistration;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.Set;
import static com.goodcontent.lineage.worldshaping.inheritance.InheritanceAdapters.*;

/** Pinned Complicated Bees genome API; never preserves age, mate, analysis, display or other item tags. */
final class BeeInheritance {
    private BeeInheritance() {}

    static CompoundTag capture(ItemStack stack) {
        require(!stack.isEmpty(), "Bee item is empty");
        return captureGenome(stack.getTag());
    }

    static CompoundTag captureGenome(CompoundTag itemTag) {
        require(itemTag != null && itemTag.contains(GeneticHelper.CHROMOSOME_A, Tag.TAG_COMPOUND)
                && itemTag.contains(GeneticHelper.CHROMOSOME_B, Tag.TAG_COMPOUND), "Bee must have a complete native genome");
        CompoundTag out = new CompoundTag();
        out.put("primary", itemTag.get(GeneticHelper.CHROMOSOME_A));
        out.put("secondary", itemTag.get(GeneticHelper.CHROMOSOME_B));
        validate(out);
        // Copy only the two vetted fields. Do not decode or clone the unowned item tag.
        return out.copy();
    }

    static boolean matchesGenome(CompoundTag itemTag, CompoundTag verified) {
        return itemTag != null && itemTag.contains(GeneticHelper.CHROMOSOME_A, Tag.TAG_COMPOUND)
                && itemTag.contains(GeneticHelper.CHROMOSOME_B, Tag.TAG_COMPOUND)
                && verified.getCompound("primary").equals(itemTag.getCompound(GeneticHelper.CHROMOSOME_A))
                && verified.getCompound("secondary").equals(itemTag.getCompound(GeneticHelper.CHROMOSOME_B));
    }

    static void validate(CompoundTag data) {
        keys(data, Set.of("primary", "secondary"));
        typed(data, "primary", Tag.TAG_COMPOUND); typed(data, "secondary", Tag.TAG_COMPOUND);
        var registered = new Chromosome().getGenes();
        var registeredIds = registered.keySet().stream().map(ResourceLocation::toString).collect(java.util.stream.Collectors.toSet());
        for (String key : Set.of("primary", "secondary")) {
            CompoundTag raw = data.getCompound(key);
            require(raw.getAllKeys().equals(registeredIds), "Bee chromosome must contain exactly registered genes");
            for (String gene : raw.getAllKeys()) {
                typed(raw, gene, Tag.TAG_COMPOUND);
                CompoundTag fields = raw.getCompound(gene);
                require(fields.getAllKeys().equals(registered.get(new ResourceLocation(gene)).serialize().getAllKeys()), "Unknown or missing native gene field");
                for (String field : fields.getAllKeys()) bounded(fields.get(field), 0);
                typed(fields, "dominant", Tag.TAG_BYTE);
                require(fields.getByte("dominant") == 0 || fields.getByte("dominant") == 1, "Invalid dominance flag");
                require(fields.contains("data"), "Missing gene data");
                if (gene.equals(com.accbdd.complicated_bees.bees.gene.GeneFertility.ID.toString())) validateFertility(fields);
            }
            typed(raw.getCompound(GeneSpecies.ID.toString()), "data", Tag.TAG_STRING);
        }
        // sizeInBytes walks tags recursively: check depth, shape and field bounds first.
        require(data.sizeInBytes() <= 14000, "Bee genome too large");
        for (String key : Set.of("primary", "secondary")) {
            CompoundTag raw = data.getCompound(key);
            CompoundTag species = raw.getCompound(GeneSpecies.ID.toString());
            typed(species, "data", Tag.TAG_STRING);
            ResourceLocation location = ResourceLocation.tryParse(species.getString("data"));
            require(location != null, "Invalid bee species ID");
            var registry = GeneticHelper.getRegistryAccess().registryOrThrow(SpeciesRegistration.SPECIES_REGISTRY_KEY);
            require(registry.containsKey(location) && registry.get(location) != Species.INVALID, "Unregistered bee species");
            Chromosome chromosome = Chromosome.deserialize(raw.copy());
            require(chromosome.serialize().equals(raw), "Bee genome rejected canonical native roundtrip");
            require(chromosome.getGene(GeneSpecies.ID).get() != null && chromosome.getGene(GeneSpecies.ID).get() != Species.INVALID, "Invalid native bee species");
        }
    }

    static ItemStack restore(String caste, CompoundTag data) {
        validate(data);
        require(caste.equals("princess") || caste.equals("drone"), "Unsupported bee caste");
        var item = ForgeRegistries.ITEMS.getValue(new ResourceLocation("complicated_bees", caste));
        require(item != null && item != net.minecraft.world.item.Items.AIR, "Pinned bee item missing");
        ItemStack out = GeneticHelper.setGenome(new ItemStack(item), new Genome(Chromosome.deserialize(data.getCompound("primary").copy()), Chromosome.deserialize(data.getCompound("secondary").copy())));
        require(capture(out).equals(data), "Native bee reconstruction mismatch");
        return out;
    }

    static void validateFertility(CompoundTag fields) {
        typed(fields, "data", Tag.TAG_INT);
        int count = fields.getInt("data");
        // Complicated Bees 8277762's authored chromosomes use 1–4 drones per brood.
        require(count >= 1 && count <= 4, "Bee fertility must be between 1 and 4");
    }

    static void bounded(Tag tag, int depth) {
        require(depth <= 3, "Gene nesting exceeds limit");
        if (tag instanceof NumericTag number) require(Double.isFinite(number.getAsDouble()) && Math.abs(number.getAsDouble()) <= 100000, "Unbounded gene value");
        else if (tag instanceof StringTag string) require(string.getAsString().length() <= 256, "Gene string too long");
        else if (tag instanceof IntArrayTag array) {
            int[] values = array.getAsIntArray();
            require(values.length == 2 && java.util.Arrays.stream(values).allMatch(v -> v >= 0 && v <= 128), "Invalid native territory dimensions");
        }
        else if (tag instanceof CompoundTag compound) {
            // Some native genes serialize structured data. Canonical roundtrip below is the whitelist.
            require(compound.getAllKeys().size() <= 16, "Too many gene fields");
            for (String key : compound.getAllKeys()) {
                require(key.length() <= 256, "Gene field name exceeds limit");
                bounded(compound.get(key), depth + 1);
            }
        } else throw invalid("Unsupported gene data type");
    }
}
