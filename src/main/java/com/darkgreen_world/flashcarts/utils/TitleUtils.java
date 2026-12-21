package com.darkgreen_world.flashcarts.utils;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.ColorCollection;
import net.minecraft.world.level.block.entity.SignBlockEntity;

import java.util.Arrays;
import net.minecraft.world.level.block.entity.SignTextSlot;

public abstract class TitleUtils {

    // Sign text colors. 26.4 moved them out of DyeColor into the client-only sign renderer, so they live here.
    private static final ColorCollection<Integer> TEXT_COLORS = new ColorCollection<>(
            0xFFFFFF, 0xFF681F, 0xFF00FF, 0x9AC0CD, 0xFFFF00, 0xBFFF00, 0xFF69B4, 0x808080,
            0xD3D3D3, 0x00FFFF, 0xA020F0, 0x0000FF, 0x8B4513, 0x00FF00, 0xFF0000, 0x1E1B1B
    );

    public static void clearTitle(ServerPlayer player, boolean instant) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(0, 0, instant ? 0 : 10));
    }

    public static void sendTitle(ServerPlayer player, SignBlockEntity sign, boolean reapply) {
        var lines = sign.getText(SignTextSlot.FRONT).getMessages(false).stream()
                .map(Component::getString)
                .filter(s -> !s.isBlank())
                .toList();;
        var signColor = sign.getText(SignTextSlot.FRONT).getColor();
        var color = signColor == DyeColor.BLACK ? TEXT_COLORS.pick(DyeColor.WHITE) : TEXT_COLORS.pick(signColor);
        if (!lines.isEmpty()) {
            player.connection.send(new ClientboundSetTitlesAnimationPacket(reapply ? 0 : 20, 60, 20));
            player.connection.send(
                    new ClientboundSetTitleTextPacket(
                            Component.literal(lines.getFirst()).withColor(color)
                    )
            );
        }
        if (lines.size() > 1) {
            player.connection.send(
                    new ClientboundSetSubtitleTextPacket(
                            Component.literal(String.join(" ", lines.subList(1, lines.size())))
                                    .withColor(color)
                    )
            );
        }
    }

}
