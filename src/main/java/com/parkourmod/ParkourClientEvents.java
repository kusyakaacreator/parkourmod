package com.parkourmod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Паркур-движение (клиентская сторона, так как движение игрока считает клиент):
 *  - прыжок от стены (нажать пробел в воздухе рядом со стеной)
 *  - лазание по стене (держать W, глядя на стену)
 *  - прыжок в окно на спринте выбивает стекло
 *  - клавиша V: выбить стекло ногой
 */
@Mod.EventBusSubscriber(modid = ParkourMod.MODID, value = Dist.CLIENT)
public class ParkourClientEvents {

    public static final KeyMapping KICK_KEY = new KeyMapping(
            "key.parkourmod.kick", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, "key.categories.parkourmod");

    // --- настройки ---
    private static final int MAX_STAMINA = 40;          // тиков лазания (2 секунды)
    private static final double CLIMB_SPEED = 0.22D;    // скорость подъёма
    private static final double SLIDE_SPEED = 0.10D;    // скольжение вниз когда силы кончились
    private static final double WALL_JUMP_UP = 0.62D;
    private static final double WALL_JUMP_AWAY = 0.5D;
    private static final int WALL_JUMP_COOLDOWN = 6;

    private static boolean lastJump = false;
    private static int stamina = MAX_STAMINA;
    private static int cooldown = 0;
    private static int glassCooldown = 0;
    private static int syncTimer = 0;

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !event.player.level().isClientSide) return;
        Minecraft mc = Minecraft.getInstance();
        if (event.player != mc.player) return;
        LocalPlayer player = mc.player;

        if (cooldown > 0) cooldown--;
        if (glassCooldown > 0) glassCooldown--;

        // пинок
        while (KICK_KEY.consumeClick()) {
            kick(player);
        }

        boolean jumpDown = mc.options.keyJump.isDown();
        boolean jumpPressed = jumpDown && !lastJump;
        lastJump = jumpDown;

        if (player.getAbilities().flying || player.isFallFlying() || player.isPassenger()
                || player.isSpectator() || player.isInWater() || player.isInLava() || player.onClimbable()) {
            return;
        }

        // бег в окно
        if (player.isSprinting() && player.horizontalCollision && glassCooldown == 0) {
            tryGlassDive(player);
        }

        if (player.onGround()) {
            stamina = MAX_STAMINA;
            return;
        }

        Direction wall = findWall(player);
        if (wall == null) return;

        // отскок от стены
        if (jumpPressed && cooldown == 0) {
            wallJump(player, wall);
            return;
        }

        // лазание по стене
        boolean forward = mc.options.keyUp.isDown();
        Vec3 look = player.getLookAngle();
        boolean facingWall = look.x * wall.getStepX() + look.z * wall.getStepZ() > 0.3D;
        if (forward && facingWall) {
            Vec3 m = player.getDeltaMovement();
            if (stamina > 0) {
                stamina--;
                player.setDeltaMovement(m.x, Math.max(m.y, CLIMB_SPEED), m.z);
            } else if (m.y < -SLIDE_SPEED) {
                player.setDeltaMovement(m.x, -SLIDE_SPEED, m.z);
            }
            player.fallDistance = 0.0F;
            if (++syncTimer >= 4) {
                syncTimer = 0;
                ModNetwork.CHANNEL.sendToServer(new ResetFallPacket());
            }
        }
    }

    /** Ищет стену рядом с игроком; если стен несколько - берёт ту, на которую смотрит игрок. */
    private static Direction findWall(LocalPlayer player) {
        AABB box = player.getBoundingBox().deflate(0.0D, 0.15D, 0.0D);
        Vec3 look = player.getLookAngle();
        Direction best = null;
        double bestDot = -Double.MAX_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            AABB shifted = box.move(d.getStepX() * 0.12D, 0.0D, d.getStepZ() * 0.12D);
            if (player.level().getBlockCollisions(player, shifted).iterator().hasNext()) {
                double dot = look.x * d.getStepX() + look.z * d.getStepZ();
                if (dot > bestDot) {
                    bestDot = dot;
                    best = d;
                }
            }
        }
        return best;
    }

    private static void wallJump(LocalPlayer player, Direction wall) {
        Vec3 away = new Vec3(-wall.getStepX(), 0, -wall.getStepZ());
        Vec3 horiz = away.scale(WALL_JUMP_AWAY);

        Vec3 look = player.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0, look.z);
        if (flat.lengthSqr() > 1.0E-4D) {
            flat = flat.normalize();
            if (flat.dot(away) > 0) {
                horiz = horiz.add(flat.scale(0.25D)); // если смотришь от стены - летишь дальше
            }
        }

        player.setDeltaMovement(horiz.x, WALL_JUMP_UP, horiz.z);
        cooldown = WALL_JUMP_COOLDOWN;
        stamina = MAX_STAMINA;
        player.fallDistance = 0.0F;
        ModNetwork.CHANNEL.sendToServer(new ResetFallPacket());
        player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                SoundEvents.WOOL_STEP, SoundSource.PLAYERS, 0.8F, 1.3F, false);
    }

    private static void tryGlassDive(LocalPlayer player) {
        Vec3 look = player.getLookAngle();
        Direction dir = Direction.getNearest(look.x, 0.0D, look.z);
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos pos = BlockPos.containing(
                    player.getX() + dir.getStepX() * 0.7D,
                    player.getY() + dy + 0.1D,
                    player.getZ() + dir.getStepZ() * 0.7D);
            if (GlassUtil.isGlass(player.level().getBlockState(pos))) {
                ModNetwork.CHANNEL.sendToServer(new PopGlassPacket(pos, false));
                glassCooldown = 5;
            }
        }
    }

    private static void kick(LocalPlayer player) {
        HitResult hit = player.pick(3.5D, 1.0F, false);
        if (hit instanceof BlockHitResult bhr && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = bhr.getBlockPos();
            if (GlassUtil.isGlass(player.level().getBlockState(pos))) {
                ModNetwork.CHANNEL.sendToServer(new PopGlassPacket(pos, true));
            }
        }
    }
}
