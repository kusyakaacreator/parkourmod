package com.parkourmod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;

public class GlassUtil {

    public static boolean isGlass(BlockState state) {
        return state.is(Tags.Blocks.GLASS) || state.is(Tags.Blocks.GLASS_PANES);
    }

    /**
     * Стекло НЕ ломается (нет частиц и звука разбития) - оно выпадает из рамы целиком
     * как предмет и отлетает в сторону удара.
     */
    public static boolean popOut(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(pos);
        if (!isGlass(state)) return false;
        if (player.isSpectator() || !level.mayInteract(player, pos)) return false;
        if (player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) return false;

        Vec3 look = player.getLookAngle();
        Vec3 dir = new Vec3(look.x, 0, look.z);
        dir = dir.lengthSqr() < 1.0E-4 ? Vec3.ZERO : dir.normalize();

        // убираем блок (если окно было с водой - оставляем воду)
        level.setBlock(pos, state.getFluidState().createLegacyBlock(), Block.UPDATE_ALL);

        Item item = state.getBlock().asItem();
        if (item != Items.AIR) {
            ItemEntity drop = new ItemEntity(level,
                    pos.getX() + 0.5 + dir.x * 0.4,
                    pos.getY() + 0.5,
                    pos.getZ() + 0.5 + dir.z * 0.4,
                    new ItemStack(item));
            drop.setDeltaMovement(dir.x * 0.25, 0.12, dir.z * 0.25);
            drop.setDefaultPickUpDelay();
            level.addFreshEntity(drop);
        }

        // глухой "стук" вместо звука разбитого стекла
        level.playSound(null, pos, state.getSoundType().getHitSound(), SoundSource.BLOCKS, 1.0F, 0.6F);
        level.gameEvent(player, GameEvent.BLOCK_DESTROY, pos);
        return true;
    }
}
