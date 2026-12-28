package com.goodcontent.lineage.harness;

import com.goodcontent.lineage.SchematicannonSubstitutionAccess;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

@Mod(VisualHarnessMod.MOD_ID)
public final class VisualHarnessMod {
    public static final String MOD_ID = "lineage_visual_harness";
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(ResourceLocation.fromNamespaceAndPath(MOD_ID, "capture")).networkProtocolVersion(() -> "1")
            .clientAcceptedVersions("1"::equals).serverAcceptedVersions("1"::equals).simpleChannel();

    public VisualHarnessMod() {
        CHANNEL.messageBuilder(CapturePacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(CapturePacket::encode).decoder(CapturePacket::decode)
                .consumerMainThread(CapturePacket::handle).add();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("wlmvisual").requires(source -> source.hasPermission(2))
                .then(Commands.literal("prepare").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> prepare(EntityArgument.getPlayer(context, "player")))))
                .then(Commands.literal("capture").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("name", StringArgumentType.word()).executes(context -> capture(
                                context.getSource(), EntityArgument.getPlayer(context, "player"), StringArgumentType.getString(context, "name")))))));
    }

    private static int prepare(ServerPlayer player) {
        var level = player.serverLevel();
        var server = level.getServer();
        BlockPos pos = player.blockPosition().east(2);
        boolean owned;
        try {
            owned = server.isDedicatedServer() && CannonVisualAdmission.owns(server.getServerDirectory().toPath(),
                    server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT),
                    System.getProperty("world_axioms.cannonVisualRoot"));
        } catch (java.io.IOException | IllegalArgumentException unsafe) { owned = false; }
        var placed = CannonVisualAdmission.place(owned,
                () -> level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)
                        && level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null,
                () -> level.setBlockAndUpdate(pos, AllBlocks.SCHEMATICANNON.getDefaultState()),
                () -> level.getBlockEntity(pos));
        if (!(placed instanceof SchematicannonBlockEntity cannon) || !(placed instanceof SchematicannonSubstitutionAccess access)) {
            player.sendSystemMessage(Component.literal("Visual cannon requires a marked disposable fixture world and a loaded empty position."));
            return 0;
        }
        access.worldLifecycleManager$setSubstitution(
                ResourceLocation.fromNamespaceAndPath("minecraft", "stone"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "cobblestone"));
        cannon.checklist.required.clear();
        cannon.checklist.gathered.clear();
        cannon.checklist.required.put(Blocks.STONE.asItem(), 48);
        cannon.checklist.gathered.put(Blocks.STONE.asItem(), 12);
        cannon.checklist.required.put(Blocks.COBBLESTONE.asItem(), 8);
        cannon.checklist.gathered.put(Blocks.COBBLESTONE.asItem(), 40);
        cannon.checklist.required.put(Blocks.OAK_PLANKS.asItem(), 24);
        cannon.checklist.gathered.put(Blocks.OAK_PLANKS.asItem(), 24);
        cannon.sendData();
        NetworkHooks.openScreen(player, cannon, cannon::sendToMenu);
        player.getServer().sendSystemMessage(Component.literal("WLM_VISUAL prepared real Schematicannon menu at " + pos));
        return 1;
    }

    private static int capture(net.minecraft.commands.CommandSourceStack source, ServerPlayer player, String name) {
        if (!VisualCaptureQueue.validName(name)) {
            source.sendFailure(Component.literal("Capture name must be 1–" + VisualCaptureQueue.MAX_NAME + " letters, digits, dots, underscores or hyphens and begin with a letter or digit."));
            return 0;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new CapturePacket(name));
        source.sendSuccess(() -> Component.literal("WLM_VISUAL capture request sent: " + name), false);
        return 1;
    }

    record CapturePacket(String name) {
        static void encode(CapturePacket packet, FriendlyByteBuf buffer) { buffer.writeUtf(packet.name, VisualCaptureQueue.MAX_NAME); }
        static CapturePacket decode(FriendlyByteBuf buffer) { return new CapturePacket(buffer.readUtf(VisualCaptureQueue.MAX_NAME)); }
        static void handle(CapturePacket packet, java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context> supplier) {
            supplier.get().setPacketHandled(true);
            VisualHarnessScreenshot.request(packet.name);
        }
    }
}
