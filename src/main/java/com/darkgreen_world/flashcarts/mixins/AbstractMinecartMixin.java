package com.darkgreen_world.flashcarts.mixins;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.minecart.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.darkgreen_world.flashcarts.Flashcarts;
import com.darkgreen_world.flashcarts.utils.ExpressUtils;
import com.darkgreen_world.flashcarts.utils.TitleUtils;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractMinecart.class)
public abstract class AbstractMinecartMixin extends VehicleEntity {

	@Shadow
	@Final
	private static ImmutableMap<Pose, ImmutableList<Integer>> POSE_DISMOUNT_HEIGHTS;

	@Unique
	private final AbstractMinecart self = (AbstractMinecart) (Object) this;

	@Unique
	private boolean standingStill = false;

	@Mutable
	@Final
	@Shadow
	private MinecartBehavior behavior;

	public AbstractMinecartMixin(EntityType<?> entityType, Level level) {
		super(entityType, level);
	}

	@WrapOperation(method = "<init>(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/level/Level;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;useExperimentalMovement(Lnet/minecraft/world/level/Level;)Z"))
	private boolean initWithCorrectBehavior(Level level, Operation<Boolean> original) {
		return true;
	}

	@Inject(method = "<init>(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/level/Level;)V", at= @At("RETURN"))
	public void forceSync(EntityType<?> entityType, Level level, CallbackInfo ci) {
		needsSync = true;
	}

	@Inject(at = @At("HEAD"), method = "tick")
	public void tick(CallbackInfo ci) {
		var speed = getSpeedBlocksPerSecond();
		getPassengers().forEach(p -> {
			if (p instanceof ServerPlayer player && tickCount % 2 == 0) {
				var speedometer = Flashcarts.config.shouldShowSpeedometer();
				var speedBar = Flashcarts.config.shouldShowSpeedBar();
				var stationTitle = Flashcarts.config.shouldShowStationTitle();
				var stringBuilder = new StringBuilder();
				if (speed > Flashcarts.config.getHaltSpeedThreshold()) {
					if (speedBar) {
						int bars = (int) Math.floor(speed / Flashcarts.config.getPlayerMinecartConfig().getMaxSpeed() * 10);
						stringBuilder
							.append("§a").repeat("▮", Math.min(bars, 6))
							.append("§e").repeat("▮", Math.clamp(bars - 6, 0, 2))
							.append("§6").repeat("▮", Math.clamp(bars - 8, 0, 1))
							.append("§c").repeat("▮", Math.clamp(bars - 9, 0, 1))
							.append("§7").repeat("▮", 10 - bars);
					}
					if (stationTitle && standingStill) {
						TitleUtils.clearTitle(player, false);
						standingStill = false;
					}
				} else {
					if (speedBar) {
						stringBuilder.append("§7").repeat("▮", 10);
					}
					if (stationTitle && self.level().getBlockEntity(self.blockPosition().below().below()) instanceof SignBlockEntity sign) {
						TitleUtils.sendTitle(player, sign, standingStill);
					}
					standingStill = true;
				}
				var message = Component.literal(stringBuilder.toString());
				if (speedometer) {
					var shownSpeed = speed > Flashcarts.config.getHaltSpeedThreshold() ? speed : 0;
					var speedText = Component.translatable("flash_carts.speedometer", String.format("%,6.2f", shownSpeed));
					message.append(speedBar ? speedText.withStyle(ChatFormatting.GRAY) : speedText);
				}
				if (speedBar || speedometer) {
					player.sendSystemMessage(message, true);
				}
			}
		});
		// Clients keep the new behavior, as it is the only one that processes minecart movement packets.
		if (tickCount % 5 != 0 || level().isClientSide()) return;
		if (Flashcarts.config.shouldUseExperimentalPhysics(self)) {
			if (this.behavior instanceof OldMinecartBehavior) {
				this.behavior = new NewMinecartBehavior(self);
			}
		}
		else {
			if (this.behavior instanceof NewMinecartBehavior) {
				this.behavior = new OldMinecartBehavior(self);
			}
		}
	}

	@Unique
	private double getSpeedBlocksPerSecond() {
		var cartConfig = Flashcarts.config.getConfigForMinecart(self);
		if (cartConfig == null) {
			return self.getKnownSpeed().length() * 20;
		}
		return Math.min(this.getKnownSpeed().length() * 20, cartConfig.getMaxSpeed());
	}

	// A destroyed express minecart drops the express variant of its item.
	@Override
	public @Nullable ItemEntity spawnAtLocation(ServerLevel level, ItemStack itemStack, Vec3 offset) {
		if (itemStack.is(getDropItem()) && ExpressUtils.isExpress(self)) {
			ExpressUtils.makeExpress(itemStack, getType());
		}
		return super.spawnAtLocation(level, itemStack, offset);
	}

// override experimental physics checks

	@WrapOperation(method = "getCurrentBlockPosOrRailBelow", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;useExperimentalMovement(Lnet/minecraft/world/level/Level;)Z"))
	private boolean getCurrentBlockPosOrRailBelow(Level level, Operation<Boolean> original) {
		return behavior instanceof NewMinecartBehavior;
	}

	@WrapOperation(method = "pushOtherMinecart", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;useExperimentalMovement(Lnet/minecraft/world/level/Level;)Z"))
	private boolean pushOtherMinecart(Level level, Operation<Boolean> original) {
		return behavior instanceof NewMinecartBehavior;
	}

	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;useExperimentalMovement(Lnet/minecraft/world/level/Level;)Z"))
	private boolean move(Level level, Operation<Boolean> original) {
		return behavior instanceof NewMinecartBehavior;
	}

	@WrapOperation(method = "applyEffectsFromBlocks", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;useExperimentalMovement(Lnet/minecraft/world/level/Level;)Z"))
	private boolean applyEffectsFromBlocks(Level level, Operation<Boolean> original) {
		return behavior instanceof NewMinecartBehavior;
	}

	// always true for anything else, no matter the world settings

	@WrapMethod(method = "useExperimentalMovement")
	private static boolean forceExperimentalMovement(Level level, Operation<Boolean> original) {
		return true;
	}

	@Inject(method = "getDismountLocationForPassenger", at = @At("HEAD"), cancellable = true)
	private void flashcarts$dismountSideways(LivingEntity passenger, CallbackInfoReturnable<Vec3> cir) {
		Direction dir = flashcarts$dismountDirection();
		if (dir.getAxis() == Direction.Axis.Y) {
			return;
		}

		Direction right = dir.getClockWise();
		Direction left = right.getOpposite();
		Direction back = dir.getOpposite();
		int[][] sideOffsets = new int[][]{
			{right.getStepX(), right.getStepZ()},
			{left.getStepX(), left.getStepZ()},
			{back.getStepX() + right.getStepX(), back.getStepZ() + right.getStepZ()},
			{back.getStepX() + left.getStepX(), back.getStepZ() + left.getStepZ()},
			{dir.getStepX() + right.getStepX(), dir.getStepZ() + right.getStepZ()},
			{dir.getStepX() + left.getStepX(), dir.getStepZ() + left.getStepZ()}
		};

		BlockPos basePos = blockPosition();
		BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
		Level level = level();

		for (Pose pose : passenger.getDismountPoses()) {
			ImmutableList<Integer> heights = POSE_DISMOUNT_HEIGHTS.get(pose);
			if (heights == null) {
				continue;
			}
			EntityDimensions dimensions = passenger.getDimensions(pose);
			float halfWidth = Math.min(dimensions.width(), 1.0F) / 2.0F;
			AABB localBox = new AABB(-halfWidth, 0.0, -halfWidth, halfWidth, dimensions.height(), halfWidth);

			for (int yOffset : heights) {
				for (int[] offset : sideOffsets) {
					mutablePos.set(basePos.getX() + offset[0], basePos.getY() + yOffset, basePos.getZ() + offset[1]);
					double floorHeight = level.getBlockFloorHeight(
						DismountHelper.nonClimbableShape(level, mutablePos),
						() -> DismountHelper.nonClimbableShape(level, mutablePos.below())
					);
					if (!DismountHelper.isBlockFloorValid(floorHeight)) {
						continue;
					}
					Vec3 target = Vec3.upFromBottomCenterOf(mutablePos, floorHeight);
					if (DismountHelper.canDismountTo(level, passenger, localBox.move(target))) {
						passenger.setPose(pose);
						cir.setReturnValue(target);
						return;
					}
				}
			}
		}
	}

	@Unique
	private Direction flashcarts$dismountDirection() {
		Vec3 mv = getDeltaMovement();
		if (mv.horizontalDistanceSqr() > 1.0E-6) {
			return Direction.getApproximateNearest(mv.x, 0.0, mv.z);
		}

		Level level = level();
		BlockPos railPos = blockPosition();
		BlockState state = level.getBlockState(railPos);
		if (!(state.getBlock() instanceof BaseRailBlock)) {
			state = level.getBlockState(railPos.below());
		}
		if (state.getBlock() instanceof BaseRailBlock rail) {
			RailShape shape = state.getValue(rail.getShapeProperty());
			switch (shape) {
				case NORTH_SOUTH, ASCENDING_NORTH, ASCENDING_SOUTH -> {
					return Direction.NORTH;
				}
				case EAST_WEST, ASCENDING_EAST, ASCENDING_WEST -> {
					return Direction.EAST;
				}
				default -> {
				}
			}
		}

		if (behavior instanceof NewMinecartBehavior) {
			return self.getDirection().getClockWise();
		}

		return self.getMotionDirection();
	}

}
