package com.goodcontent.lineage;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public final class WorldCondenserBlockEntity extends BlockEntity implements MenuProvider {
    private boolean pouring;
    public WorldCondenserBlockEntity(BlockPos pos, BlockState state) {
        super(PrestigeRegistry.WORLD_CONDENSER_BLOCK_ENTITY.get(), pos, state);
    }

    public boolean isPouring() { return pouring; }

    void setPouring(boolean value) {
        if (pouring == value) return;
        pouring = value;
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) setPouring(CondenserStageVisual.pouring(serverLevel, worldPosition));
    }

    @Override public void load(CompoundTag tag) {
        super.load(tag);
        pouring = tag.getBoolean("Pouring");
    }

    @Override public CompoundTag getUpdateTag() {
        CompoundTag tag = saveWithoutMetadata();
        tag.putBoolean("Pouring", level instanceof ServerLevel serverLevel && CondenserStageVisual.pouring(serverLevel, worldPosition));
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public Component getDisplayName() {
        return Component.translatable("screen.lineage.world_condenser");
    }

    @Nullable @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new WorldCondenserMenu(id, inventory, worldPosition);
    }
}
