package com.geoforge.mod.mixin;

import com.geoforge.mod.world.LocalRain;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Snow, cauldrons and lightning fall where it rains; the game no longer starts rain for the whole world by itself. */
@Mixin(ServerLevel.class)
public class ServerRainMixin {
    @Shadow @Final private ServerLevelData serverLevelData;

    @ModifyExpressionValue(method = "tickPrecipitation", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean geoforge$falls(boolean everywhere, BlockPos pos) {
        return LocalRain.raining((ServerLevel) (Object) this, pos, everywhere);
    }

    @ModifyExpressionValue(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean geoforge$rainsOnChunk(boolean everywhere, LevelChunk chunk, int randomTicks) {
        return LocalRain.raining((ServerLevel) (Object) this, chunk.getPos().getMiddleBlockPosition(0), everywhere);
    }

    @ModifyExpressionValue(method = "tickChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isThundering()Z"))
    private boolean geoforge$thundersOnChunk(boolean everywhere, LevelChunk chunk, int randomTicks) {
        return LocalRain.thundering((ServerLevel) (Object) this, chunk.getPos().getMiddleBlockPosition(0), everywhere);
    }

    /** The game counts its delays to the next rain down: they never arrive. What /weather starts still ends on time. */
    @Inject(method = "advanceWeatherCycle", at = @At("HEAD"))
    private void geoforge$noRainByItself(CallbackInfo ci) {
        if (LocalRain.model((ServerLevel) (Object) this) == null) return;
        if (!serverLevelData.isRaining() && serverLevelData.getRainTime() < 12000) serverLevelData.setRainTime(12000);
        if (!serverLevelData.isThundering() && serverLevelData.getThunderTime() < 12000) serverLevelData.setThunderTime(12000);
    }
}
