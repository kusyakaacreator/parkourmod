package com.parkourmod;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public class ModNetwork {
    private static final String PROTOCOL = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ParkourMod.MODID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, ResetFallPacket.class,
                ResetFallPacket::encode, ResetFallPacket::decode, ResetFallPacket::handle);
        CHANNEL.registerMessage(id++, PopGlassPacket.class,
                PopGlassPacket::encode, PopGlassPacket::decode, PopGlassPacket::handle);
    }
}
