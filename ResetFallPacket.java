package com.parkourmod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Клиент -> сервер: сбросить дистанцию падения (чтобы не получать урон при лазании/отскоке от стены). */
public record ResetFallPacket() {
    public static void encode(ResetFallPacket msg, FriendlyByteBuf buf) {
    }

    public static ResetFallPacket decode(FriendlyByteBuf buf) {
        return new ResetFallPacket();
    }

    public static void handle(ResetFallPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player != null) {
                player.fallDistance = 0.0F;
            }
        });
        ctx.setPacketHandled(true);
    }
}
