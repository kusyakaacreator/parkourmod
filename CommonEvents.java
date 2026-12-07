package com.parkourmod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = ParkourMod.MODID)
public class CommonEvents {

    /** Удар рукой по стеклу/окну: оно выпадает, а не разбивается. */
    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) return;
        Player player = event.getEntity();
        if (player.isSpectator()) return;

        BlockState state = player.level().getBlockState(event.getPos());
        if (!GlassUtil.isGlass(state)) return;

        event.setCanceled(true);
        if (!player.level().isClientSide && player instanceof ServerPlayer sp) {
            GlassUtil.popOut(sp, event.getPos());
        }
    }

    /** Кувырок: если в момент приземления зажат Shift - урон от падения сильно меньше. */
    @SubscribeEvent
    public static void onFall(LivingFallEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.isShiftKeyDown() && event.getDistance() > 3.0F) {
            event.setDamageMultiplier(event.getDamageMultiplier() * 0.3F);
            player.level().playSound(null, player.blockPosition(), SoundEvents.WOOL_FALL, SoundSource.PLAYERS, 0.8F, 1.0F);
        }
    }
}
