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
 * Клиентская система паркура для Minecraft 1.20.1 / Forge.
 * Движение рассчитано на быстрые погони и комбинации с сохранением инерции.
 */
@Mod.EventBusSubscriber(modid = ParkourMod.MODID, value = Dist.CLIENT)
public class ParkourClientEvents {

    public static final KeyMapping KICK_KEY = key("key.parkourmod.kick", GLFW.GLFW_KEY_V);
    public static final KeyMapping DASH_KEY = key("key.parkourmod.dash", GLFW.GLFW_KEY_R);
    public static final KeyMapping GRAPPLE_KEY = key("key.parkourmod.grapple", GLFW.GLFW_KEY_G);

    private static final int MAX_STAMINA = 40;
    private static final double CLIMB_SPEED = 0.22D;
    private static final double WALL_SLIDE_SPEED = 0.10D;
    private static final double WALL_JUMP_UP = 0.62D;
    private static final double WALL_JUMP_AWAY = 0.52D;
    private static final int WALL_JUMP_COOLDOWN = 6;
    private static final int DASH_COOLDOWN = 36;
    private static final double DASH_POWER = 1.28D;
    private static final double DOUBLE_JUMP_POWER = 0.48D;
    private static final int WALL_RUN_MAX_TICKS = 34;
    private static final int SLIDE_DURATION = 12;
    private static final int LEDGE_GRAB_MAX_TICKS = 80;
    private static final double GRAPPLE_RANGE = 24.0D;

    private static boolean lastJump;
    private static boolean doubleJumpAvailable = true;
    private static boolean hanging;
    private static int stamina = MAX_STAMINA;
    private static int wallJumpCooldown;
    private static int dashCooldown;
    private static int glassCooldown;
    private static int wallRunTicks;
    private static boolean wallRunLocked;
    private static int slideTicks;
    private static int hangingTicks;
    private static int syncTimer;
    private static Vec3 grapplePoint;

    private static KeyMapping key(String translation, int keyCode) {
        return new KeyMapping(translation, KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, keyCode, "key.categories.parkourmod");
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !event.player.level().isClientSide) return;
        Minecraft mc = Minecraft.getInstance();
        if (event.player != mc.player || mc.player == null) return;
        LocalPlayer player = mc.player;

        if (wallJumpCooldown > 0) wallJumpCooldown--;
        if (dashCooldown > 0) dashCooldown--;
        if (glassCooldown > 0) glassCooldown--;

        while (KICK_KEY.consumeClick()) kick(player);

        boolean jumpDown = mc.options.keyJump.isDown();
        boolean jumpPressed = jumpDown && !lastJump;
        lastJump = jumpDown;

        if (player.getAbilities().flying || player.isFallFlying() || player.isPassenger()
                || player.isSpectator() || player.isInWater() || player.isInLava() || player.onClimbable()) {
            resetTemporaryState();
            return;
        }

        // Dash можно использовать как на земле, так и в воздухе.
        while (DASH_KEY.consumeClick()) {
            if (dashCooldown == 0) dash(player, mc);
        }

        // Крюк цепляется за блок, пока клавиша G удерживается.
        while (GRAPPLE_KEY.consumeClick()) startGrapple(player);
        if (grapplePoint != null) {
            if (GRAPPLE_KEY.isDown()) {
                pullWithGrapple(player);
            } else {
                grapplePoint = null;
            }
        }

        if (player.isSprinting() && player.horizontalCollision && glassCooldown == 0) {
            tryGlassDive(player);
        }

        if (player.onGround()) {
            stamina = MAX_STAMINA;
            doubleJumpAvailable = true;
            wallRunTicks = 0;
            wallRunLocked = false;
            hanging = false;
            hangingTicks = 0;
        }

        // Подкат: удерживать Shift во время быстрого движения.
        if (handleSlide(player, mc)) return;

        // Если игрок уже схватился за край, Space подтягивает его наверх, Shift отпускает.
        if (hanging) {
            handleLedgeHang(player, mc, jumpPressed);
            return;
        }

        if (player.onGround()) return;

        Direction wall = findWall(player);

        // Отскок от стены имеет приоритет над двойным прыжком.
        if (jumpPressed && wall != null && wallJumpCooldown == 0) {
            wallJump(player, wall);
            return;
        }

        // Если рядом нет стены, второе нажатие Space даёт дополнительный прыжок.
        if (jumpPressed && doubleJumpAvailable) {
            doubleJump(player);
            return;
        }

        // Автоматический захват края во время падения.
        if (wall != null && player.getDeltaMovement().y <= 0.08D && canGrabLedge(player, wall)) {
            hanging = true;
            hangingTicks = 0;
            player.setDeltaMovement(0.0D, 0.0D, 0.0D);
            player.fallDistance = 0.0F;
            syncFallDistance();
            player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                    SoundEvents.CHAIN_HIT, SoundSource.PLAYERS, 0.65F, 1.2F, false);
            return;
        }

        // Бег по стене: спринт + движение вдоль стены, находящейся сбоку.
        if (handleWallRun(player, mc)) return;

        // Подъём по стене: смотреть на стену и держать W.
        if (wall != null) {
            boolean forward = mc.options.keyUp.isDown();
            Vec3 look = player.getLookAngle();
            boolean facingWall = look.x * wall.getStepX() + look.z * wall.getStepZ() > 0.3D;
            if (forward && facingWall) {
                Vec3 movement = player.getDeltaMovement();
                if (stamina > 0) {
                    stamina--;
                    player.setDeltaMovement(movement.x, Math.max(movement.y, CLIMB_SPEED), movement.z);
                } else if (movement.y < -WALL_SLIDE_SPEED) {
                    player.setDeltaMovement(movement.x, -WALL_SLIDE_SPEED, movement.z);
                }
                player.fallDistance = 0.0F;
                syncFallDistanceIfNeeded();
            }
        }
    }

    private static void resetTemporaryState() {
        hanging = false;
        hangingTicks = 0;
        wallRunTicks = 0;
        wallRunLocked = false;
        slideTicks = 0;
        grapplePoint = null;
    }

    /** Подкат с сохранением горизонтальной инерции. */
    private static boolean handleSlide(LocalPlayer player, Minecraft mc) {
        Vec3 movement = player.getDeltaMovement();
        double speed = Math.sqrt(movement.x * movement.x + movement.z * movement.z);
        boolean sprintIntent = player.isSprinting() || mc.options.keySprint.isDown() || speed > 0.22D;

        if (player.onGround() && mc.options.keyShift.isDown() && sprintIntent && speed > 0.08D) {
            slideTicks = SLIDE_DURATION;
        }

        if (slideTicks <= 0 || !player.onGround()) return false;

        double currentSpeed = Math.sqrt(movement.x * movement.x + movement.z * movement.z);
        if (currentSpeed < 0.08D) {
            slideTicks = 0;
            return false;
        }

        // Небольшое затухание позволяет проскользить дальше, но не разгоняет игрока бесконечно.
        double keep = currentSpeed > 0.48D ? 0.985D : 1.015D;
        player.setDeltaMovement(movement.x * keep, movement.y, movement.z * keep);
        slideTicks--;
        player.fallDistance = 0.0F;
        if (slideTicks == SLIDE_DURATION - 1) {
            player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                    SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.45F, 0.75F, false);
        }
        return true;
    }

    /** Позволяет бежать вдоль боковой поверхности, не теряя скорость при падении. */
    private static boolean handleWallRun(LocalPlayer player, Minecraft mc) {
        Vec3 movement = player.getDeltaMovement();
        Vec3 horizontal = new Vec3(movement.x, 0.0D, movement.z);
        boolean sprinting = player.isSprinting() || mc.options.keySprint.isDown();
        if (!sprinting || horizontal.lengthSqr() < 0.012D) {
            wallRunTicks = 0;
            wallRunLocked = false;
            return false;
        }

        Direction sideWall = findSideWall(player, horizontal.normalize());
        if (sideWall == null) {
            wallRunTicks = 0;
            wallRunLocked = false;
            return false;
        }
        if (wallRunLocked) return false;

        wallRunTicks++;
        if (wallRunTicks >= WALL_RUN_MAX_TICKS) wallRunLocked = true;
        double vertical = Math.max(movement.y, -0.10D);
        if (wallRunTicks < 18) vertical = Math.max(vertical, -0.015D);
        double boost = wallRunTicks < 18 ? 1.012D : 1.0D;
        player.setDeltaMovement(movement.x * boost, vertical, movement.z * boost);
        player.fallDistance = 0.0F;
        syncFallDistanceIfNeeded();
        if (wallRunTicks == 1) {
            player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                    SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.35F, 1.45F, false);
        }
        return true;
    }

    /** Ищет стену с одной из сторон относительно направления движения. */
    private static Direction findSideWall(LocalPlayer player, Vec3 direction) {
        if (direction.lengthSqr() < 1.0E-4D) return null;
        Vec3 side = new Vec3(-direction.z, 0.0D, direction.x);
        AABB box = player.getBoundingBox().deflate(0.0D, 0.12D, 0.0D);
        AABB left = box.move(side.x * 0.13D, 0.0D, side.z * 0.13D);
        if (hasCollision(player, left)) return Direction.getNearest(side.x, 0.0D, side.z);
        AABB right = box.move(-side.x * 0.13D, 0.0D, -side.z * 0.13D);
        if (hasCollision(player, right)) return Direction.getNearest(-side.x, 0.0D, -side.z);
        return null;
    }

    /** Проверяет, есть ли опора на уровне рук и свободное место над ней. */
    private static boolean canGrabLedge(LocalPlayer player, Direction wall) {
        Vec3 look = player.getLookAngle();
        double facing = look.x * wall.getStepX() + look.z * wall.getStepZ();
        if (facing < 0.25D) return false;

        AABB box = player.getBoundingBox();
        double splitY = Math.min(box.maxY, box.minY + 0.88D);
        AABB lowerBody = new AABB(box.minX, box.minY + 0.12D, box.minZ,
                box.maxX, splitY, box.maxZ).move(wall.getStepX() * 0.14D, 0.0D, wall.getStepZ() * 0.14D);
        AABB upperBody = new AABB(box.minX, splitY, box.minZ,
                box.maxX, box.maxY, box.maxZ).move(wall.getStepX() * 0.14D, 0.0D, wall.getStepZ() * 0.14D);
        return hasCollision(player, lowerBody) && !hasCollision(player, upperBody);
    }

    private static void handleLedgeHang(LocalPlayer player, Minecraft mc, boolean jumpPressed) {
        hangingTicks++;
        player.setDeltaMovement(0.0D, 0.0D, 0.0D);
        player.fallDistance = 0.0F;
        if (++syncTimer >= 4) syncFallDistance();

        if (jumpPressed) {
            Vec3 look = player.getLookAngle();
            Vec3 away = new Vec3(look.x, 0.0D, look.z);
            if (away.lengthSqr() > 1.0E-4D) away = away.normalize().scale(0.18D);
            player.setDeltaMovement(away.x, 0.48D, away.z);
            player.fallDistance = 0.0F;
            hanging = false;
            hangingTicks = 0;
            doubleJumpAvailable = true;
            player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                    SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.PLAYERS, 0.65F, 1.15F, false);
            syncFallDistance();
        } else if (mc.options.keyShift.isDown() || hangingTicks >= LEDGE_GRAB_MAX_TICKS) {
            hanging = false;
            hangingTicks = 0;
        }
    }

    /** Отскок от стены с частичным сохранением уже набранной скорости. */
    private static void wallJump(LocalPlayer player, Direction wall) {
        Vec3 away = new Vec3(-wall.getStepX(), 0.0D, -wall.getStepZ());
        Vec3 old = player.getDeltaMovement();
        Vec3 momentum = new Vec3(old.x, 0.0D, old.z).scale(0.35D);
        Vec3 horizontal = away.scale(WALL_JUMP_AWAY).add(momentum);
        double max = 0.95D;
        if (horizontal.length() > max) horizontal = horizontal.normalize().scale(max);

        player.setDeltaMovement(horizontal.x, WALL_JUMP_UP, horizontal.z);
        wallJumpCooldown = WALL_JUMP_COOLDOWN;
        stamina = MAX_STAMINA;
        doubleJumpAvailable = true;
        player.fallDistance = 0.0F;
        syncFallDistance();
        player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                SoundEvents.WOOL_STEP, SoundSource.PLAYERS, 0.8F, 1.3F, false);
    }

    /** Второй прыжок в воздухе. */
    private static void doubleJump(LocalPlayer player) {
        Vec3 movement = player.getDeltaMovement();
        player.setDeltaMovement(movement.x * 1.04D, DOUBLE_JUMP_POWER, movement.z * 1.04D);
        doubleJumpAvailable = false;
        player.fallDistance = 0.0F;
        syncFallDistance();
        player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.55F, 1.25F, false);
    }

    /** Рывок по направлению WASD; при отсутствии ввода используется направление взгляда. */
    private static void dash(LocalPlayer player, Minecraft mc) {
        Vec3 direction = getInputDirection(player, mc);
        Vec3 old = player.getDeltaMovement();
        Vec3 horizontal = direction.scale(DASH_POWER).add(new Vec3(old.x, 0.0D, old.z).scale(0.22D));
        if (horizontal.length() > 1.65D) horizontal = horizontal.normalize().scale(1.65D);
        player.setDeltaMovement(horizontal.x, Math.max(old.y, 0.02D), horizontal.z);
        dashCooldown = DASH_COOLDOWN;
        player.fallDistance = 0.0F;
        syncFallDistance();
        player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.7F, 1.35F, false);
    }

    private static Vec3 getInputDirection(LocalPlayer player, Minecraft mc) {
        double forwardInput = (mc.options.keyUp.isDown() ? 1.0D : 0.0D)
                - (mc.options.keyDown.isDown() ? 1.0D : 0.0D);
        double sideInput = (mc.options.keyRight.isDown() ? 1.0D : 0.0D)
                - (mc.options.keyLeft.isDown() ? 1.0D : 0.0D);

        Vec3 look = player.getLookAngle();
        Vec3 forward = new Vec3(look.x, 0.0D, look.z);
        if (forward.lengthSqr() < 1.0E-4D) forward = new Vec3(0.0D, 0.0D, 1.0D);
        forward = forward.normalize();
        Vec3 right = new Vec3(forward.z, 0.0D, -forward.x);
        Vec3 result = forward.scale(forwardInput).add(right.scale(sideInput));
        return result.lengthSqr() < 1.0E-4D ? forward : result.normalize();
    }

    /** Захватывает блок в прицеле и тянет игрока к точке зацепа, пока G удерживается. */
    private static void startGrapple(LocalPlayer player) {
        HitResult hit = player.pick(GRAPPLE_RANGE, 1.0F, false);
        if (hit.getType() != HitResult.Type.BLOCK || !(hit instanceof BlockHitResult blockHit)) return;
        Vec3 point = blockHit.getLocation();
        if (player.distanceToSqr(point) > GRAPPLE_RANGE * GRAPPLE_RANGE) return;
        grapplePoint = point;
        player.level().playLocalSound(player.getX(), player.getY(), player.getZ(),
                SoundEvents.FISHING_BOBBER_THROW, SoundSource.PLAYERS, 0.7F, 1.1F, false);
    }

    private static void pullWithGrapple(LocalPlayer player) {
        if (grapplePoint == null) return;
        Vec3 from = player.position().add(0.0D, player.getBbHeight() * 0.45D, 0.0D);
        Vec3 to = grapplePoint.subtract(from);
        double distance = to.length();
        if (distance < 1.6D) {
            grapplePoint = null;
            return;
        }

        Vec3 pull = to.normalize().scale(0.13D);
        Vec3 movement = player.getDeltaMovement().add(pull);
        double maxSpeed = 1.15D;
        if (movement.length() > maxSpeed) movement = movement.normalize().scale(maxSpeed);
        player.setDeltaMovement(movement);
        player.fallDistance = 0.0F;
        syncFallDistanceIfNeeded();
    }

    private static void syncFallDistanceIfNeeded() {
        if (++syncTimer >= 4) syncFallDistance();
    }

    private static void syncFallDistance() {
        syncTimer = 0;
        ModNetwork.CHANNEL.sendToServer(new ResetFallPacket());
    }

    private static boolean hasCollision(LocalPlayer player, AABB box) {
        return player.level().getBlockCollisions(player, box).iterator().hasNext();
    }

    /** Ищет стену рядом с игроком; если стен несколько - выбирает ближайшую к направлению взгляда. */
    private static Direction findWall(LocalPlayer player) {
        AABB box = player.getBoundingBox().deflate(0.0D, 0.15D, 0.0D);
        Vec3 look = player.getLookAngle();
        Direction best = null;
        double bestDot = -Double.MAX_VALUE;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            AABB shifted = box.move(direction.getStepX() * 0.12D, 0.0D, direction.getStepZ() * 0.12D);
            if (hasCollision(player, shifted)) {
                double dot = look.x * direction.getStepX() + look.z * direction.getStepZ();
                if (dot > bestDot) {
                    bestDot = dot;
                    best = direction;
                }
            }
        }
        return best;
    }

    private static void tryGlassDive(LocalPlayer player) {
        Vec3 look = player.getLookAngle();
        Direction direction = Direction.getNearest(look.x, 0.0D, look.z);
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos pos = BlockPos.containing(
                    player.getX() + direction.getStepX() * 0.7D,
                    player.getY() + dy + 0.1D,
                    player.getZ() + direction.getStepZ() * 0.7D);
            if (GlassUtil.isGlass(player.level().getBlockState(pos))) {
                ModNetwork.CHANNEL.sendToServer(new PopGlassPacket(pos, false));
                glassCooldown = 5;
            }
        }
    }

    private static void kick(LocalPlayer player) {
        HitResult hit = player.pick(3.5D, 1.0F, false);
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = blockHit.getBlockPos();
            if (GlassUtil.isGlass(player.level().getBlockState(pos))) {
                ModNetwork.CHANNEL.sendToServer(new PopGlassPacket(pos, true));
            }
        }
    }
}
