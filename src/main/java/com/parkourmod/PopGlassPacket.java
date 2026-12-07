package com.parkourmod;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Клиент -> сервер: выбить стекло (пинок или прыжок в окно на спринте). */
public record PopGlassPacket(BlockPos pos, boolean kick) {
    public static void encode(PopGlassPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeBoolean(msg.kick);
    }

    public static PopGlassPacket decode(FriendlyByteBuf buf) {
        return new PopGlassPacket(buf.readBlockPos(), buf.readBoolean());
    }

    public static void handle(PopGlassPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 36.0D) return;
            if (!player.level().isLoaded(msg.pos)) return;
            if (GlassUtil.popOut(player, msg.pos) && msg.kick) {
                player.swing(InteractionHand.MAIN_HAND, true);
            }
        });
        ctx.setPacketHandled(true);
    }
}
